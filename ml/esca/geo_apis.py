"""SQLite-cached Windows HTTP geospatial, climate, soil, DEM, EO STAC, and GBIF enrichers."""

from __future__ import annotations

import calendar
import json
import math
import sqlite3
import tempfile
import threading
import time
import urllib.parse
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Iterable, Optional

import numpy as np
import requests

from ml.esca.config import (
    CHELSA_BIO_BASE_URL,
    ERA5_ARCHIVE_URL,
    GBIF_MATCH_URL,
    NASA_POWER_CLIMATOLOGY_URL,
    NASA_POWER_MONTHLY_URL,
    OPEN_METEO_ELEVATION_URL,
    PC_STAC_URL,
    SOILGRIDS_URL,
    SQLITE_CACHE_PATH,
    ensure_directories,
)
from ml.esca.terrain_climate_math import (
    cmi_willmott,
    de_martonne_aridity,
    dem_stencil_metrics,
    fao56_et0_day_mm,
    fao_aridity_index,
)

SOILGRIDS_WCS_BASE = "https://maps.isric.org/mapserv"
SOILGRIDS_PROPS = ("phh2o", "clay", "sand", "silt", "soc", "cec", "bdod", "nitrogen")
SOILGRIDS_DEPTHS = ("0-5cm", "5-15cm", "15-30cm")
SOILGRIDS_DEPTH_WEIGHTS = {"0-5cm": 5.0 / 30.0, "5-15cm": 10.0 / 30.0, "15-30cm": 15.0 / 30.0}
SOILGRIDS_DFACTORS = {
    "phh2o": 10.0,
    "clay": 10.0,
    "sand": 10.0,
    "silt": 10.0,
    "soc": 10.0,
    "cec": 10.0,
    "bdod": 100.0,
    "nitrogen": 100.0,
}


class GeoApiCache:
    """Thread-safe SQLite key-value cache for verified external API responses."""

    def __init__(self, db_path: Path = SQLITE_CACHE_PATH) -> None:
        ensure_directories()
        self.db_path = db_path
        self._lock = threading.Lock()
        with self._connect() as conn:
            conn.execute(
                """
                CREATE TABLE IF NOT EXISTS api_cache (
                    provider TEXT NOT NULL,
                    cache_key TEXT NOT NULL,
                    payload_json TEXT NOT NULL,
                    fetched_at TEXT NOT NULL,
                    PRIMARY KEY (provider, cache_key)
                )
                """
            )
            conn.commit()

    def _connect(self) -> sqlite3.Connection:
        return sqlite3.connect(str(self.db_path), timeout=30.0)

    def get(self, provider: str, key: str) -> Optional[dict[str, Any]]:
        with self._lock:
            with self._connect() as conn:
                row = conn.execute(
                    "SELECT payload_json FROM api_cache WHERE provider = ? AND cache_key = ?",
                    (provider, key),
                ).fetchone()
        if row is None:
            return None
        return json.loads(row[0])

    def put(self, provider: str, key: str, payload: dict[str, Any]) -> None:
        now = datetime.now(timezone.utc).isoformat()
        encoded = json.dumps(payload, allow_nan=True)
        with self._lock:
            with self._connect() as conn:
                conn.execute(
                    """
                    INSERT OR REPLACE INTO api_cache (provider, cache_key, payload_json, fetched_at)
                    VALUES (?, ?, ?, ?)
                    """,
                    (provider, key, encoded, now),
                )
                conn.commit()


def _coord_key(lat: float, lon: float, decimals: int = 4) -> str:
    return f"{round(float(lat), decimals):.{decimals}f},{round(float(lon), decimals):.{decimals}f}"


def _request_json_with_retry(
    session: requests.Session,
    url: str,
    params: Optional[dict[str, Any]] = None,
    timeout: int = 45,
    max_retries: int = 5,
    backoff_base: float = 1.5,
) -> dict[str, Any] | list[Any]:
    """Perform resilient HTTP GET returning JSON or raising after retries."""
    last_err: Optional[Exception] = None
    for attempt in range(max_retries):
        try:
            resp = session.get(url, params=params, timeout=timeout)
            if resp.status_code == 429 or 500 <= resp.status_code < 600:
                last_err = RuntimeError(f"HTTP {resp.status_code}: {resp.text[:160]}")
                retry_after = float(resp.headers.get("Retry-After", backoff_base * (2**attempt)))
                time.sleep(min(retry_after, 30.0))
                continue
            resp.raise_for_status()
            return resp.json()
        except Exception as exc:  # noqa: BLE001
            last_err = exc
            time.sleep(backoff_base * (attempt + 1))
    raise RuntimeError(f"GET {url} failed after {max_retries} attempts: {last_err}")


def _request_bytes_with_retry(
    session: requests.Session,
    url: str,
    params: Optional[dict[str, Any]] = None,
    timeout: int = 60,
    max_retries: int = 5,
) -> bytes:
    last_err: Optional[Exception] = None
    for attempt in range(max_retries):
        try:
            resp = session.get(url, params=params, timeout=timeout)
            if resp.status_code == 429 or 500 <= resp.status_code < 600:
                time.sleep(min(2.0 * (attempt + 1), 25.0))
                continue
            resp.raise_for_status()
            return resp.content
        except Exception as exc:  # noqa: BLE001
            last_err = exc
            time.sleep(1.5 * (attempt + 1))
    raise RuntimeError(f"Binary GET {url} failed after {max_retries} attempts: {last_err}")


def _summarize_era5_daily(daily: dict[str, list[Any]]) -> dict[str, Any]:
    """Aggregate 30-year Open-Meteo ERA5-Land daily time series into physical climatology & extremes."""
    dates = daily.get("time", [])
    tmean = np.array([np.nan if v is None else float(v) for v in daily.get("temperature_2m_mean", [])])
    tmax = np.array([np.nan if v is None else float(v) for v in daily.get("temperature_2m_max", [])])
    tmin = np.array([np.nan if v is None else float(v) for v in daily.get("temperature_2m_min", [])])
    pr = np.array([np.nan if v is None else float(v) for v in daily.get("precipitation_sum", [])])
    et0 = np.array([np.nan if v is None else float(v) for v in daily.get("et0_fao_evapotranspiration", [])])

    if len(dates) == 0 or np.all(np.isnan(tmean)):
        return {"era5_available": False}

    years = np.array([int(d[:4]) for d in dates])
    months = np.array([int(d[5:7]) for d in dates])
    unique_years = np.unique(years)

    # Monthly climatology across all years (12 months)
    monthly_tmean = []
    monthly_tmax = []
    monthly_tmin = []
    monthly_pr_mean = []
    for m in range(1, 13):
        mask = months == m
        n_yrs_m = max(1, len(np.unique(years[mask])))
        monthly_tmean.append(float(np.nanmean(tmean[mask])))
        monthly_tmax.append(float(np.nanmean(tmax[mask])))
        monthly_tmin.append(float(np.nanmean(tmin[mask])))
        monthly_pr_mean.append(float(np.nansum(pr[mask]) / n_yrs_m))

    monthly_tmean_arr = np.array(monthly_tmean)
    monthly_pr_arr = np.array(monthly_pr_mean)

    temp_mean = float(np.nanmean(tmean))
    temp_warmest_max = float(np.nanmax(monthly_tmax))
    temp_coldest_min = float(np.nanmin(monthly_tmin))
    thermal_amp = temp_warmest_max - temp_coldest_min
    temp_seasonality_sd = float(np.nanstd(monthly_tmean_arr, ddof=1))

    precip_annual = float(np.sum(monthly_pr_arr))
    precip_mean_m = float(np.mean(monthly_pr_arr))
    precip_cv = float((np.std(monthly_pr_arr, ddof=1) / max(precip_mean_m, 1e-6)) * 100.0)

    # Driest 3 consecutive months & warmest 3 consecutive months (circular across Dec-Jan)
    pr_ext = np.concatenate([monthly_pr_arr, monthly_pr_arr[:2]])
    q_pr = [float(np.sum(pr_ext[i : i + 3])) for i in range(12)]
    t_ext = np.concatenate([monthly_tmean_arr, monthly_tmean_arr[:2]])
    q_t = [float(np.mean(t_ext[i : i + 3])) for i in range(12)]
    precip_driest_q = float(min(q_pr))
    warmest_q_idx = int(np.argmax(q_t))
    precip_warmest_q = float(q_pr[warmest_q_idx])

    et0_annual = float(np.nansum(et0) / max(1, len(unique_years)))
    ai_fao = fao_aridity_index(precip_annual, et0_annual)
    ai_dm = de_martonne_aridity(precip_annual, temp_mean)
    cmi_val = cmi_willmott(precip_annual, et0_annual)

    # Per-year hydrological & thermal statistics -> observed historical P10/P90 extremes
    annual_precip_vals = []
    annual_et0_vals = []
    annual_ai_vals = []
    annual_hot_tmax_vals = []
    dry_month_counts_lt100 = []
    dry_month_counts_bg = []

    for y in unique_years:
        ymask = years == y
        if np.sum(ymask) < 300:
            continue
        p_y = float(np.nansum(pr[ymask]))
        e_y = float(np.nansum(et0[ymask]))
        annual_precip_vals.append(p_y)
        annual_et0_vals.append(e_y)
        if e_y > 0:
            annual_ai_vals.append(p_y / e_y)
        m_tmax_y = [float(np.nanmean(tmax[ymask & (months == m)])) for m in range(1, 13)]
        annual_hot_tmax_vals.append(max(m_tmax_y))
        m_pr_y = [float(np.nansum(pr[ymask & (months == m)])) for m in range(1, 13)]
        m_tm_y = [float(np.nanmean(tmean[ymask & (months == m)])) for m in range(1, 13)]
        dry_month_counts_lt100.append(sum(1 for pv in m_pr_y if pv < 100.0))
        dry_month_counts_bg.append(sum(1 for pv, tv in zip(m_pr_y, m_tm_y) if pv < 2.0 * tv))

    p10_precip = float(np.percentile(annual_precip_vals, 10)) if annual_precip_vals else None
    p90_tmax = float(np.percentile(annual_hot_tmax_vals, 90)) if annual_hot_tmax_vals else None
    p10_ai_fao = float(np.percentile(annual_ai_vals, 10)) if annual_ai_vals else None
    p10_cmi = (
        cmi_willmott(p10_precip, float(np.nanmean(annual_et0_vals)))
        if p10_precip is not None and annual_et0_vals
        else None
    )

    return {
        "era5_available": True,
        "era5_years": len(annual_precip_vals),
        "era5_temp_mean_c": round(temp_mean, 4),
        "era5_temp_warmest_max_c": round(temp_warmest_max, 4),
        "era5_temp_coldest_min_c": round(temp_coldest_min, 4),
        "era5_thermal_amplitude_c": round(thermal_amp, 4),
        "era5_temp_seasonality_sd_c": round(temp_seasonality_sd, 4),
        "era5_precip_annual_mm": round(precip_annual, 3),
        "era5_precip_seasonality_cv": round(precip_cv, 3),
        "era5_precip_driest_quarter_mm": round(precip_driest_q, 3),
        "era5_precip_warmest_quarter_mm": round(precip_warmest_q, 3),
        "era5_et0_annual_mm": round(et0_annual, 3),
        "era5_ai_fao": round(ai_fao, 5) if ai_fao is not None else None,
        "era5_ai_dm": round(ai_dm, 4),
        "era5_cmi": round(cmi_val, 5) if cmi_val is not None else None,
        "era5_dry_months_lt100": round(float(np.mean(dry_month_counts_lt100)), 3) if dry_month_counts_lt100 else None,
        "era5_dry_months_bg": round(float(np.mean(dry_month_counts_bg)), 3) if dry_month_counts_bg else None,
        "era5_p10_precip_mm": round(p10_precip, 3) if p10_precip is not None else None,
        "era5_p90_tmax_warmest_c": round(p90_tmax, 4) if p90_tmax is not None else None,
        "era5_p10_ai_fao": round(p10_ai_fao, 5) if p10_ai_fao is not None else None,
        "era5_p10_cmi": round(p10_cmi, 5) if p10_cmi is not None else None,
    }


def fetch_chelsa_climatology_batch(
    coords: Iterable[tuple[float, float]],
    cache: GeoApiCache,
    decimals: int = 2,
) -> dict[str, dict[str, Any]]:
    """Sample CHELSA v2.1 (1 km) bioclimatic & Penman PET COGs once per layer in batch."""
    import rasterio

    unique_keys: dict[str, tuple[float, float]] = {}
    for lat, lon in coords:
        k = _coord_key(lat, lon, decimals=decimals)
        if k not in unique_keys:
            unique_keys[k] = (float(lat), float(lon))

    results: dict[str, dict[str, Any]] = {}
    missing: list[tuple[str, float, float]] = []
    for k, (lat, lon) in unique_keys.items():
        cached = cache.get("chelsa_v21", k)
        if cached is not None:
            results[k] = cached
        else:
            missing.append((k, lat, lon))

    if not missing:
        return results

    layer_map = {
        "bio1": "clim_temp_mean_c",
        "bio4": "clim_temp_seasonality_sd",
        "bio5": "clim_temp_warmest_max_c",
        "bio6": "clim_temp_coldest_min_c",
        "bio7": "clim_thermal_amplitude_c",
        "bio12": "clim_precip_annual_mm",
        "bio15": "clim_precip_seasonality_cv",
        "bio17": "clim_precip_driest_quarter_mm",
        "bio18": "clim_precip_warmest_quarter_mm",
        "pet_penman_mean": "_pet_month_mm",
    }
    xy = [(lon, lat) for _, lat, lon in missing]
    per_point: dict[str, dict[str, Any]] = {k: {"chelsa_available": False} for k, _, _ in missing}

    for chelsa_var, out_key in layer_map.items():
        url = f"{CHELSA_BIO_BASE_URL}/CHELSA_{chelsa_var}_1981-2010_V.2.1.tif"
        try:
            with rasterio.open(url) as src:
                scale = float(src.scales[0]) if src.scales else 1.0
                offset = float(src.offsets[0]) if src.offsets else 0.0
                nodata = src.nodata
                vals = list(src.sample(xy))
                for (k, _, _), arr in zip(missing, vals):
                    raw = float(arr[0])
                    if math.isnan(raw) or (nodata is not None and raw == nodata) or raw >= 65500:
                        per_point[k][out_key] = None
                    else:
                        per_point[k][out_key] = round(raw * scale + offset, 4)
                        per_point[k]["chelsa_available"] = True
        except Exception:
            for k, _, _ in missing:
                per_point[k][out_key] = None

    for k, _, _ in missing:
        rec = per_point[k]
        pet_m = rec.pop("_pet_month_mm", None)
        pet_ann = (pet_m * 12.0) if (pet_m is not None and pet_m > 0) else None
        p_ann = rec.get("clim_precip_annual_mm")
        t_mean = rec.get("clim_temp_mean_c")
        rec["clim_pet_annual_mm"] = round(pet_ann, 3) if pet_ann is not None else None
        ai_f = fao_aridity_index(p_ann, pet_ann) if (p_ann is not None and pet_ann is not None) else None
        rec["clim_ai_fao"] = round(ai_f, 5) if ai_f is not None else None
        rec["clim_ai_dm"] = (
            round(de_martonne_aridity(p_ann, t_mean), 4)
            if (p_ann is not None and t_mean is not None)
            else None
        )
        cmi_v = cmi_willmott(p_ann, pet_ann) if (p_ann is not None and pet_ann is not None) else None
        rec["clim_cmi"] = round(cmi_v, 5) if cmi_v is not None else None
        cache.put("chelsa_v21", k, rec)
        results[k] = rec
    return results


def fetch_nasa_power_monthly_batch(
    coords: Iterable[tuple[float, float]],
    cache: GeoApiCache,
    start_year: int = 1995,
    end_year: int = 2024,
    decimals: int = 2,
) -> dict[str, dict[str, Any]]:
    """Fetch 30-year NASA POWER monthly series and compute FAO-56 Penman ET0 & P10/P90 climate extremes."""
    unique_keys: dict[str, tuple[float, float]] = {}
    for lat, lon in coords:
        k = _coord_key(lat, lon, decimals=decimals)
        if k not in unique_keys:
            unique_keys[k] = (round(float(lat), decimals), round(float(lon), decimals))

    results: dict[str, dict[str, Any]] = {}
    session = requests.Session()
    doy_mid = [15, 45, 74, 105, 135, 166, 196, 227, 258, 288, 319, 349]

    for k, (rlat, rlon) in unique_keys.items():
        cached = cache.get("nasa_power_monthly_v1", k)
        if cached is not None:
            results[k] = cached
            continue
        params = {
            "parameters": "T2M,T2M_MAX,T2M_MIN,PRECTOTCORR,RH2M,ALLSKY_SFC_SW_DWN,WS2M",
            "community": "AG",
            "longitude": f"{rlon:.4f}",
            "latitude": f"{rlat:.4f}",
            "start": str(start_year),
            "end": str(end_year),
            "format": "JSON",
        }
        try:
            raw = _request_json_with_retry(session, NASA_POWER_MONTHLY_URL, params=params, timeout=45)
            pb = raw.get("properties", {}).get("parameter", {})
            fill = float(raw.get("header", {}).get("fill_value", -999.0))
            t2m_s = pb.get("T2M", {})
            tmax_s = pb.get("T2M_MAX", {})
            tmin_s = pb.get("T2M_MIN", {})
            pr_s = pb.get("PRECTOTCORR", {})
            rh_s = pb.get("RH2M", {})
            rs_s = pb.get("ALLSKY_SFC_SW_DWN", {})
            ws_s = pb.get("WS2M", {})

            def _valid(d: dict[str, Any], ym: str) -> Optional[float]:
                v = d.get(ym)
                if v is None:
                    return None
                fv = float(v)
                return None if fv <= fill + 1.0 else fv

            ann_t, ann_p, ann_et0, ann_ai, ann_hot, dry_lt100, dry_bg = [], [], [], [], [], [], []
            all_rh, all_rs, all_ws = [], [], []
            for yr in range(start_year, end_year + 1):
                m_pr, m_et0, m_tm, m_tx = [], [], [], []
                for m in range(1, 13):
                    ym = f"{yr}{m:02d}"
                    tm = _valid(t2m_s, ym)
                    tx = _valid(tmax_s, ym)
                    tn = _valid(tmin_s, ym)
                    pr_d = _valid(pr_s, ym)
                    rh = _valid(rh_s, ym)
                    rs = _valid(rs_s, ym)
                    ws = _valid(ws_s, ym)
                    if None in (tm, tx, tn, pr_d, rh, rs, ws):
                        continue
                    ndays = calendar.monthrange(yr, m)[1]
                    m_pr.append(pr_d * ndays)
                    et0_d = fao56_et0_day_mm(rlat, doy_mid[m - 1], tm, tx, tn, rh, rs, ws, elev_m=0.0)
                    m_et0.append(et0_d * ndays)
                    m_tm.append(tm)
                    m_tx.append(tx)
                    all_rh.append(rh)
                    all_rs.append(rs)
                    all_ws.append(ws)
                if len(m_pr) == 12:
                    p_y = float(sum(m_pr))
                    e_y = float(sum(m_et0))
                    ann_t.append(float(np.mean(m_tm)))
                    ann_p.append(p_y)
                    ann_et0.append(e_y)
                    ann_ai.append(p_y / max(e_y, 1.0))
                    ann_hot.append(float(max(m_tx)))
                    dry_lt100.append(sum(1 for pv in m_pr if pv < 100.0))
                    dry_bg.append(sum(1 for pv, tv in zip(m_pr, m_tm) if pv < 2.0 * tv))

            p10_pr = float(np.percentile(ann_p, 10)) if ann_p else None
            p90_tx = float(np.percentile(ann_hot, 90)) if ann_hot else None
            p10_ai = float(np.percentile(ann_ai, 10)) if ann_ai else None
            mean_et0 = float(np.mean(ann_et0)) if ann_et0 else None
            p10_cmi = cmi_willmott(p10_pr, mean_et0) if (p10_pr is not None and mean_et0) else None
            payload = {
                "power_available": bool(ann_p),
                "power_years": len(ann_p),
                "power_t2m_c": round(float(np.mean(ann_t)), 4) if ann_t else None,
                "power_precip_annual_mm": round(float(np.mean(ann_p)), 3) if ann_p else None,
                "power_et0_annual_mm": round(mean_et0, 3) if mean_et0 is not None else None,
                "power_rh2m_pct": round(float(np.mean(all_rh)), 3) if all_rh else None,
                "power_solar_mj_m2_day": round(float(np.mean(all_rs)), 3) if all_rs else None,
                "power_wind_ws2m_ms": round(float(np.mean(all_ws)), 3) if all_ws else None,
                "power_dry_months_lt100": round(float(np.mean(dry_lt100)), 3) if dry_lt100 else None,
                "power_dry_months_bg": round(float(np.mean(dry_bg)), 3) if dry_bg else None,
                "power_p10_precip_mm": round(p10_pr, 3) if p10_pr is not None else None,
                "power_p90_tmax_warmest_c": round(p90_tx, 4) if p90_tx is not None else None,
                "power_p10_ai_fao": round(p10_ai, 5) if p10_ai is not None else None,
                "power_p10_cmi": round(p10_cmi, 5) if p10_cmi is not None else None,
            }
        except Exception as exc:  # noqa: BLE001
            payload = {"power_available": False, "error": str(exc)}
        cache.put("nasa_power_monthly_v1", k, payload)
        results[k] = payload
        time.sleep(0.15)
    session.close()
    return results


def fetch_nasa_power_batch(
    coords: Iterable[tuple[float, float]],
    cache: GeoApiCache,
    decimals: int = 2,
) -> dict[str, dict[str, Any]]:
    """Fetch NASA POWER 30-year climatology (T2M, PRECTOTCORR, RH2M, SW_DWN, WS2M)."""
    unique_keys: dict[str, tuple[float, float]] = {}
    for lat, lon in coords:
        # NASA POWER grid is 0.5 deg; deduplicate at 2 decimals safely
        k = _coord_key(lat, lon, decimals=decimals)
        if k not in unique_keys:
            unique_keys[k] = (round(float(lat), decimals), round(float(lon), decimals))

    results: dict[str, dict[str, Any]] = {}
    session = requests.Session()
    for k, (rlat, rlon) in unique_keys.items():
        cached = cache.get("nasa_power_v1", k)
        if cached is not None:
            results[k] = cached
            continue
        params = {
            "parameters": "T2M,PRECTOTCORR,RH2M,ALLSKY_SFC_SW_DWN,WS2M",
            "community": "AG",
            "longitude": f"{rlon:.4f}",
            "latitude": f"{rlat:.4f}",
            "format": "JSON",
        }
        try:
            raw = _request_json_with_retry(session, NASA_POWER_CLIMATOLOGY_URL, params=params, timeout=45)
            param_block = raw.get("properties", {}).get("parameter", {})

            def _ann(name: str, is_sum: bool = False) -> Optional[float]:
                series = param_block.get(name, {})
                ann = series.get("ANN")
                if ann is not None and float(ann) > -900:
                    val = float(ann)
                    return val * 365.25 if is_sum else val
                return None

            payload = {
                "power_available": True,
                "power_t2m_c": _ann("T2M"),
                "power_precip_annual_mm": _ann("PRECTOTCORR", is_sum=True),
                "power_rh2m_pct": _ann("RH2M"),
                "power_solar_kwh_m2_day": _ann("ALLSKY_SFC_SW_DWN"),
                "power_wind_ws2m_ms": _ann("WS2M"),
            }
        except Exception as exc:  # noqa: BLE001
            payload = {"power_available": False, "error": str(exc)}
        cache.put("nasa_power_v1", k, payload)
        results[k] = payload
        time.sleep(0.2)
    return results


def fetch_soilgrids_point(
    lat: float,
    lon: float,
    cache: GeoApiCache,
    session: Optional[requests.Session] = None,
) -> dict[str, Any]:
    """Query ISRIC SoilGrids v2.0 REST for depth-weighted 0-30cm physical properties & Q05/Q95."""
    k = _coord_key(lat, lon, decimals=4)
    cached = cache.get("soilgrids_v2", k)
    if cached is not None:
        return cached

    own_sess = session is None
    sess = session or requests.Session()
    params = [
        ("lon", f"{lon:.5f}"),
        ("lat", f"{lat:.5f}"),
        *[("property", p) for p in SOILGRIDS_PROPS],
        *[("depth", d) for d in SOILGRIDS_DEPTHS],
        ("value", "mean"),
        ("value", "Q0.05"),
        ("value", "Q0.95"),
    ]
    url = f"{SOILGRIDS_URL}?{urllib.parse.urlencode(params)}"
    out: dict[str, Any] = {"soilgrids_available": False}
    try:
        data = _request_json_with_retry(sess, url, timeout=45, max_retries=4)
        layers = data.get("properties", {}).get("layers", [])
        parsed_any = False
        for layer in layers:
            prop = layer.get("name")
            if prop not in SOILGRIDS_DFACTORS:
                continue
            dfac = SOILGRIDS_DFACTORS[prop]
            weighted_mean = 0.0
            weighted_q05 = 0.0
            weighted_q95 = 0.0
            weight_sum_m = 0.0
            weight_sum_q = 0.0
            for depth in layer.get("depths", []):
                label = depth.get("label")
                if label not in SOILGRIDS_DEPTH_WEIGHTS:
                    continue
                w = SOILGRIDS_DEPTH_WEIGHTS[label]
                vals = depth.get("values", {})
                if vals.get("mean") is not None:
                    weighted_mean += w * (float(vals["mean"]) / dfac)
                    weight_sum_m += w
                if vals.get("Q0.05") is not None and vals.get("Q0.95") is not None:
                    weighted_q05 += w * (float(vals["Q0.05"]) / dfac)
                    weighted_q95 += w * (float(vals["Q0.95"]) / dfac)
                    weight_sum_q += w
            if weight_sum_m > 0:
                mean_val = weighted_mean / weight_sum_m
                out[f"soil_{prop}_mean"] = round(mean_val, 4)
                parsed_any = True
            if weight_sum_q > 0:
                q05_val = weighted_q05 / weight_sum_q
                q95_val = weighted_q95 / weight_sum_q
                out[f"soil_{prop}_q05"] = round(q05_val, 4)
                out[f"soil_{prop}_q95"] = round(q95_val, 4)
                out[f"soil_{prop}_iqr90"] = round(max(0.0, q95_val - q05_val), 4)
        out["soilgrids_available"] = parsed_any
    except Exception as exc:  # noqa: BLE001
        out["error"] = str(exc)
    finally:
        if own_sess:
            sess.close()

    cache.put("soilgrids_v2", k, out)
    return out


def fetch_soilgrids_batch(
    coords: Iterable[tuple[float, float]],
    cache: GeoApiCache,
    decimals: int = 4,
    sleep_sec: float = 0.45,
) -> dict[str, dict[str, Any]]:
    """Fetch ISRIC SoilGrids v2.0 across unique coordinates with polite rate limiting."""
    unique: dict[str, tuple[float, float]] = {}
    for lat, lon in coords:
        k = _coord_key(lat, lon, decimals=decimals)
        if k not in unique:
            unique[k] = (float(lat), float(lon))

    results: dict[str, dict[str, Any]] = {}
    session = requests.Session()
    for k, (lat, lon) in unique.items():
        had = cache.get("soilgrids_v2", _coord_key(lat, lon, decimals=4))
        res = fetch_soilgrids_point(lat, lon, cache, session=session)
        results[k] = res
        if had is None:
            time.sleep(sleep_sec)
    session.close()
    return results


def fetch_soilgrids_wcs_points(
    points: list[tuple[float, float]],
    region_boxes: list[tuple[str, float, float, float, float]],
    cache: GeoApiCache,
    props: tuple[str, ...] = ("phh2o", "clay", "sand", "soc", "cec", "bdod"),
) -> list[dict[str, Any]]:
    """Sample exact 250m SoilGrids GeoTIFFs via WCS GetCoverage per bounding box (Stage 0 fast path)."""
    import rasterio

    # Map region -> GeoTIFF crops per (prop, stat)
    out_rows = [{} for _ in points]
    session = requests.Session()

    for box_name, min_lon, min_lat, max_lon, max_lat in region_boxes:
        pad = 0.03
        sub_lon = f"Long({min_lon - pad:.4f},{max_lon + pad:.4f})"
        sub_lat = f"Lat({min_lat - pad:.4f},{max_lat + pad:.4f})"

        box_indices = [
            idx
            for idx, (lat, lon) in enumerate(points)
            if (min_lat - 1e-6) <= lat <= (max_lat + 1e-6)
            and (min_lon - 1e-6) <= lon <= (max_lon + 1e-6)
        ]
        if not box_indices:
            continue
        box_xy = [(points[i][1], points[i][0]) for i in box_indices]

        for prop in props:
            dfac = SOILGRIDS_DFACTORS[prop]
            for stat_name, stat_key in (("mean", "mean"), ("Q0.05", "q05"), ("Q0.95", "q95")):
                coverage_id = f"{prop}_0-5cm_{stat_name}"
                cache_key = f"{box_name}:{coverage_id}"
                tif_dir = cache.db_path.parent / "soilgrids_wcs"
                tif_dir.mkdir(parents=True, exist_ok=True)
                tif_path = tif_dir / f"{box_name}_{coverage_id}.tif"

                if not tif_path.exists() or tif_path.stat().st_size < 100:
                    params = [
                        ("map", f"/map/{prop}.map"),
                        ("SERVICE", "WCS"),
                        ("VERSION", "2.0.1"),
                        ("REQUEST", "GetCoverage"),
                        ("COVERAGEID", coverage_id),
                        ("FORMAT", "image/tiff"),
                        ("SUBSET", sub_lon),
                        ("SUBSET", sub_lat),
                        ("SUBSETTINGCRS", "http://www.opengis.net/def/crs/EPSG/0/4326"),
                    ]
                    url = f"{SOILGRIDS_WCS_BASE}?{urllib.parse.urlencode(params)}"
                    raw_bytes = _request_bytes_with_retry(session, url, timeout=60)
                    with tempfile.NamedTemporaryFile(delete=False, dir=str(tif_dir), suffix=".tif") as tmp:
                        tmp.write(raw_bytes)
                        tmp_path = Path(tmp.name)
                    tmp_path.replace(tif_path)
                    time.sleep(0.25)

                with rasterio.open(tif_path) as src:
                    # SoilGrids WCS output CRS is usually Homolosine or EPSG:4326 depending on OUTPUTCRS
                    if src.crs and src.crs.to_epsg() != 4326:
                        from pyproj import Transformer

                        transformer = Transformer.from_crs("EPSG:4326", src.crs, always_xy=True)
                        sample_coords = [transformer.transform(x, y) for x, y in box_xy]
                    else:
                        sample_coords = box_xy
                    nodata = src.nodata
                    sampled = list(src.sample(sample_coords))
                    for idx, val_arr in zip(box_indices, sampled):
                        v = float(val_arr[0])
                        is_masked = (
                            math.isnan(v)
                            or (nodata is not None and v == nodata)
                            or v <= -30000
                            or (prop in ("phh2o", "bdod", "cec") and v <= 0.0)
                        )
                        if is_masked:
                            out_rows[idx][f"soil_{prop}_{stat_key}"] = None
                        else:
                            out_rows[idx][f"soil_{prop}_{stat_key}"] = round(v / dfac, 4)

            for idx in box_indices:
                q05 = out_rows[idx].get(f"soil_{prop}_q05")
                q95 = out_rows[idx].get(f"soil_{prop}_q95")
                if q05 is not None and q95 is not None:
                    out_rows[idx][f"soil_{prop}_iqr90"] = round(max(0.0, q95 - q05), 4)
                else:
                    out_rows[idx][f"soil_{prop}_iqr90"] = None

        # Zeroed SoilGrids urban/water mask pixels lack pH and bulk density across all layers
        for idx in box_indices:
            if out_rows[idx].get("soil_phh2o_mean") is None and out_rows[idx].get("soil_bdod_mean") is None:
                for prop in props:
                    for suffix in ("mean", "q05", "q95", "iqr90"):
                        out_rows[idx][f"soil_{prop}_{suffix}"] = None

    session.close()
    return out_rows


def fetch_dem_stencil_batch(
    coords: Iterable[tuple[float, float]],
    cache: GeoApiCache,
    step_deg: float = 0.0008333333,
    decimals: int = 4,
) -> dict[str, dict[str, Any]]:
    """Compute Horn slope, aspect, Riley TRI, and TPI using 3x3 Open-Meteo Copernicus DEM stencils."""
    unique: dict[str, tuple[float, float]] = {}
    for lat, lon in coords:
        k = _coord_key(lat, lon, decimals=decimals)
        if k not in unique:
            unique[k] = (float(lat), float(lon))

    results: dict[str, dict[str, Any]] = {}
    missing: list[tuple[str, float, float]] = []
    for k, (lat, lon) in unique.items():
        cached = cache.get("dem_stencil_v1", k)
        if cached is not None:
            results[k] = cached
        else:
            missing.append((k, lat, lon))

    # Open-Meteo elevation supports up to 100 coordinates -> 11 sites x 9 stencil pts = 99 coords/call
    session = requests.Session()
    sites_per_call = 10
    for start in range(0, len(missing), sites_per_call):
        chunk = missing[start : start + sites_per_call]
        stencil_lats: list[str] = []
        stencil_lons: list[str] = []
        for _, lat, lon in chunk:
            cos_lat = max(0.05, abs(math.cos(math.radians(lat))))
            dlon = step_deg / cos_lat
            for d_y in (step_deg, 0.0, -step_deg):
                for d_x in (-dlon, 0.0, dlon):
                    stencil_lats.append(f"{lat + d_y:.6f}")
                    stencil_lons.append(f"{lon + d_x:.6f}")

        params = {"latitude": ",".join(stencil_lats), "longitude": ",".join(stencil_lons)}
        raw = _request_json_with_retry(session, OPEN_METEO_ELEVATION_URL, params=params, timeout=45)
        elevs = raw.get("elevation", [])
        for idx, (k, lat, _) in enumerate(chunk):
            block = [float(v) for v in elevs[idx * 9 : (idx + 1) * 9]]
            if len(block) == 9:
                z_grid = [block[0:3], block[3:6], block[6:9]]
                metrics = dem_stencil_metrics(z_grid, center_lat_deg=lat, step_deg=step_deg)
                metrics["dem_available"] = True
            else:
                metrics = {"dem_available": False}
            cache.put("dem_stencil_v1", k, metrics)
            results[k] = metrics
        time.sleep(0.2)
    session.close()
    return results


def sample_planetary_computer_eo(
    points: list[tuple[float, float]],
    cache: GeoApiCache,
    decimals: int = 5,
    include_dem: bool = True,
) -> list[dict[str, Any]]:
    """Sample ESA WorldCover 10m, JRC GSW 30m, and Copernicus DEM 30m 3x3 COGs via Planetary Computer STAC."""
    import planetary_computer
    import pystac_client
    import rasterio
    from pyproj import Transformer
    from rasterio.windows import Window

    results: list[Optional[dict[str, Any]]] = [None] * len(points)
    missing_indices: list[int] = []
    for idx, (lat, lon) in enumerate(points):
        k = _coord_key(lat, lon, decimals=decimals)
        cached = cache.get("pc_eo_v2", k)
        if cached is not None:
            results[idx] = cached
        else:
            missing_indices.append(idx)

    if not missing_indices:
        return [r or {} for r in results]

    # Spatial bucketing (~0.5 deg tiles) reduces STAC searches cleanly
    buckets: dict[tuple[int, int], list[int]] = {}
    for idx in missing_indices:
        lat, lon = points[idx]
        bkey = (int(math.floor(lat * 2.0)), int(math.floor(lon * 2.0)))
        buckets.setdefault(bkey, []).append(idx)

    catalog = pystac_client.Client.open(
        PC_STAC_URL,
        modifier=planetary_computer.sign_inplace,
    )

    def _window_sample(src: Any, coords_xy: list[tuple[float, float]]) -> dict[int, Any]:
        """Partition points into compact 0.1-deg raster windows so COG range reads stay ~1MB each."""
        b = src.bounds
        valid = [
            (pos, coord)
            for pos, coord in enumerate(coords_xy)
            if b.left <= coord[0] <= b.right and b.bottom <= coord[1] <= b.top
        ]
        if not valid:
            return {}
        rc_list = [src.index(coord[0], coord[1]) for _, coord in valid]
        # Group pixels into compact 1024x1024 tiles (~1MB byte range per window!)
        tile_groups: dict[tuple[int, int], list[tuple[int, int, int]]] = {}
        for (pos, _), (r, c) in zip(valid, rc_list):
            tkey = (r // 1024, c // 1024)
            tile_groups.setdefault(tkey, []).append((pos, r, c))

        out: dict[int, Any] = {}
        for items in tile_groups.values():
            r_min = max(0, min(r for _, r, _ in items) - 1)
            r_max = min(src.height - 1, max(r for _, r, _ in items) + 1)
            c_min = max(0, min(c for _, _, c in items) - 1)
            c_max = min(src.width - 1, max(c for _, _, c in items) + 1)
            win = Window(c_min, r_min, (c_max - c_min) + 1, (r_max - r_min) + 1)
            arr = src.read(1, window=win)
            for pos, r, c in items:
                rr = min(max(r - r_min, 0), arr.shape[0] - 1)
                cc = min(max(c - c_min, 0), arr.shape[1] - 1)
                out[pos] = arr[rr, cc]
        return out

    for _, idxs in buckets.items():
        lats = [points[i][0] for i in idxs]
        lons = [points[i][1] for i in idxs]
        bbox = [min(lons) - 0.01, min(lats) - 0.01, max(lons) + 0.01, max(lats) + 0.01]

        bucket_vals = {
            i: {
                "pc_wc_class": None,
                "pc_wc_quality": None,
                "pc_jrc_occurrence": None,
                "pc_jrc_seasonality": None,
                "pc_dem_elev_m": None,
                "pc_dem_slope_deg": None,
                "pc_dem_aspect_sin": None,
                "pc_dem_aspect_cos": None,
                "pc_dem_tri_m": None,
                "pc_dem_tpi_m": None,
                "pc_eo_available": False,
            }
            for i in idxs
        }

        # 1. ESA WorldCover 2021 (10m)
        wc_items = list(catalog.search(collections=["esa-worldcover"], bbox=bbox, limit=8).items())
        wc_items.sort(key=lambda it: it.id, reverse=True)
        assigned_wc: set[int] = set()
        for item in wc_items:
            rem = [i for i in idxs if i not in assigned_wc]
            if not rem:
                break
            map_href = item.assets["map"].href if "map" in item.assets else None
            qual_href = item.assets["input_quality"].href if "input_quality" in item.assets else None
            if not map_href:
                continue
            try:
                with rasterio.open(map_href) as src:
                    tr = Transformer.from_crs("EPSG:4326", src.crs, always_xy=True) if (src.crs and src.crs.to_epsg() != 4326) else None
                    xy = [tr.transform(points[i][1], points[i][0]) if tr else (points[i][1], points[i][0]) for i in rem]
                    sampled = _window_sample(src, xy)
                    if not sampled:
                        continue
                    q_sampled: dict[int, Any] = {}
                    if qual_href:
                        try:
                            with rasterio.open(qual_href) as qsrc:
                                q_sampled = _window_sample(qsrc, xy)
                        except Exception:
                            q_sampled = {}
                    for pos, i in enumerate(rem):
                        if pos not in sampled:
                            continue
                        v = int(sampled[pos])
                        if v > 0:
                            bucket_vals[i]["pc_wc_class"] = v
                            bucket_vals[i]["pc_eo_available"] = True
                            if pos in q_sampled:
                                bucket_vals[i]["pc_wc_quality"] = int(q_sampled[pos])
                            assigned_wc.add(i)
            except Exception:
                continue

        # 2. JRC Global Surface Water (30m)
        jrc_items = list(catalog.search(collections=["jrc-gsw"], bbox=bbox, limit=6).items())
        assigned_jrc: set[int] = set()
        for item in jrc_items:
            rem = [i for i in idxs if i not in assigned_jrc]
            if not rem:
                break
            occ_href = item.assets["occurrence"].href if "occurrence" in item.assets else None
            seas_href = item.assets["seasonality"].href if "seasonality" in item.assets else None
            if not occ_href:
                continue
            try:
                with rasterio.open(occ_href) as src:
                    tr = Transformer.from_crs("EPSG:4326", src.crs, always_xy=True) if (src.crs and src.crs.to_epsg() != 4326) else None
                    xy = [tr.transform(points[i][1], points[i][0]) if tr else (points[i][1], points[i][0]) for i in rem]
                    ovals = _window_sample(src, xy)
                    if not ovals:
                        continue
                    svals: dict[int, Any] = {}
                    if seas_href:
                        try:
                            with rasterio.open(seas_href) as ssrc:
                                svals = _window_sample(ssrc, xy)
                        except Exception:
                            svals = {}
                    for pos, i in enumerate(rem):
                        if pos not in ovals:
                            continue
                        ov = int(ovals[pos])
                        if ov <= 100:
                            bucket_vals[i]["pc_jrc_occurrence"] = ov
                        if pos in svals:
                            sv = int(svals[pos])
                            if sv <= 12:
                                bucket_vals[i]["pc_jrc_seasonality"] = sv
                        assigned_jrc.add(i)
            except Exception:
                continue

        # 3. Copernicus DEM GLO-30 (30m native 3x3 stencil)
        if include_dem:
            dem_items = list(catalog.search(collections=["cop-dem-glo-30"], bbox=bbox, limit=6).items())
            assigned_dem: set[int] = set()
            for item in dem_items:
                rem = [i for i in idxs if i not in assigned_dem]
                if not rem:
                    break
                dem_href = item.assets["data"].href if "data" in item.assets else None
                if not dem_href:
                    continue
                try:
                    with rasterio.open(dem_href) as src:
                        b = src.bounds
                        valid = [
                            (i, (points[i][1], points[i][0]))
                            for i in rem
                            if b.left <= points[i][1] <= b.right and b.bottom <= points[i][0] <= b.top
                        ]
                        if not valid:
                            continue
                        step_deg = abs(float(src.res[0]))
                        rc_list = [src.index(c[0], c[1]) for _, c in valid]
                        tile_groups_dem: dict[tuple[int, int], list[tuple[int, int, int]]] = {}
                        for (i, _), (r, c) in zip(valid, rc_list):
                            tile_groups_dem.setdefault((r // 1024, c // 1024), []).append((i, r, c))
                        for t_items in tile_groups_dem.values():
                            r_min = max(0, min(r for _, r, _ in t_items) - 1)
                            r_max = min(src.height - 1, max(r for _, r, _ in t_items) + 1)
                            c_min = max(0, min(c for _, _, c in t_items) - 1)
                            c_max = min(src.width - 1, max(c for _, _, c in t_items) + 1)
                            win = Window(c_min, r_min, (c_max - c_min) + 1, (r_max - r_min) + 1)
                            arr = src.read(1, window=win).astype(float)
                            for i, r, c in t_items:
                                rr, cc = r - r_min, c - c_min
                                if 1 <= rr < arr.shape[0] - 1 and 1 <= cc < arr.shape[1] - 1:
                                    z_grid = arr[rr - 1 : rr + 2, cc - 1 : cc + 2].tolist()
                                    if not any(math.isnan(v) for row in z_grid for v in row):
                                        dm = dem_stencil_metrics(z_grid, center_lat_deg=points[i][0], step_deg=step_deg)
                                        bucket_vals[i]["pc_dem_elev_m"] = round(dm["elevation_m"], 2)
                                        bucket_vals[i]["pc_dem_slope_deg"] = round(dm["horn_slope_deg"], 4)
                                        bucket_vals[i]["pc_dem_aspect_sin"] = round(dm["aspect_sin"], 4)
                                        bucket_vals[i]["pc_dem_aspect_cos"] = round(dm["aspect_cos"], 4)
                                        bucket_vals[i]["pc_dem_tri_m"] = round(dm["riley_tri_m"], 4)
                                        bucket_vals[i]["pc_dem_tpi_m"] = round(dm["tpi_m"], 4)
                                        assigned_dem.add(i)
                except Exception:
                    continue

        for i in idxs:
            lat, lon = points[i]
            k = _coord_key(lat, lon, decimals=decimals)
            cache.put("pc_eo_v2", k, bucket_vals[i])
            results[i] = bucket_vals[i]

    return [r or {} for r in results]


def gbif_species_match_batch(species_names: Iterable[str], cache: GeoApiCache) -> dict[str, dict[str, Any]]:
    """Resolve raw species strings against GBIF backbone taxonomy (SQLite-cached)."""
    unique = sorted({str(s).strip() for s in species_names if s and str(s).strip()})
    results: dict[str, dict[str, Any]] = {}
    session = requests.Session()
    for sp in unique:
        cached = cache.get("gbif_species_v1", sp)
        if cached is not None:
            results[sp] = cached
            continue
        clean = sp.replace("_", " ").strip()
        try:
            res = _request_json_with_retry(
                session, GBIF_MATCH_URL, params={"name": clean, "kingdom": "Plantae"}, timeout=20, max_retries=3
            )
            payload = {
                "gbif_match_type": res.get("matchType"),
                "gbif_canonical_name": res.get("canonicalName"),
                "gbif_species": res.get("species"),
                "gbif_genus": res.get("genus"),
                "gbif_family": res.get("family"),
                "gbif_confidence": res.get("confidence"),
                "gbif_status": res.get("status"),
            }
        except Exception as exc:  # noqa: BLE001
            payload = {"gbif_match_type": "ERROR", "error": str(exc)}
        cache.put("gbif_species_v1", sp, payload)
        results[sp] = payload
        time.sleep(0.05)
    session.close()
    return results
