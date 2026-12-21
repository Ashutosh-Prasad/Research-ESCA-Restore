"""Textbook geophysical, bioclimatic, topographic, and niche-margin formulations."""

from __future__ import annotations

import math
from typing import Iterable, Optional

EARTH_RADIUS_KM: float = 6371.0
EARTH_RADIUS_M: float = 6_371_000.0


def haversine_km(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    """Great-circle Haversine distance in kilometers."""
    phi1 = math.radians(lat1)
    phi2 = math.radians(lat2)
    d_phi = math.radians(lat2 - lat1)
    d_lam = math.radians(lon2 - lon1)
    a = (
        math.sin(d_phi / 2.0) ** 2
        + math.cos(phi1) * math.cos(phi2) * math.sin(d_lam / 2.0) ** 2
    )
    c = 2.0 * math.atan2(math.sqrt(a), math.sqrt(max(0.0, 1.0 - a)))
    return EARTH_RADIUS_KM * c


def dem_stencil_metrics(
    z_grid_3x3: list[list[float]],
    center_lat_deg: float,
    step_deg: float = 0.0008333333,
) -> dict[str, float]:
    """Compute Horn (1981) slope/aspect, Riley (1999) TRI, and Weiss TPI from a 3x3 DEM grid.

    Row 0 = North [NW, N, NE]; Row 1 = Center [W, C, E]; Row 2 = South [SW, S, SE].
    """
    if len(z_grid_3x3) != 3 or any(len(row) != 3 for row in z_grid_3x3):
        raise ValueError("z_grid_3x3 must be a 3x3 elevation matrix in meters.")

    nw, n, ne = z_grid_3x3[0]
    w, c, e = z_grid_3x3[1]
    sw, s, se = z_grid_3x3[2]

    dy_m = math.radians(step_deg) * EARTH_RADIUS_M
    cos_lat = max(0.05, abs(math.cos(math.radians(center_lat_deg))))
    dx_m = math.radians(step_deg) * EARTH_RADIUS_M * cos_lat

    dz_dx = ((ne + 2.0 * e + se) - (nw + 2.0 * w + sw)) / (8.0 * dx_m)
    dz_dy = ((sw + 2.0 * s + se) - (nw + 2.0 * n + ne)) / (8.0 * dy_m)

    slope_rad = math.atan(math.sqrt(dz_dx * dz_dx + dz_dy * dz_dy))
    slope_deg = math.degrees(slope_rad)

    if dz_dx == 0.0 and dz_dy == 0.0:
        aspect_deg = 0.0
    else:
        aspect_deg = (90.0 - math.degrees(math.atan2(-dz_dy, dz_dx))) % 360.0

    neighbors = (nw, n, ne, w, e, sw, s, se)
    riley_tri = math.sqrt(sum((z_k - c) ** 2 for z_k in neighbors))
    tpi = c - (sum(neighbors) / 8.0)

    return {
        "elevation_m": float(c),
        "horn_slope_deg": float(slope_deg),
        "horn_aspect_deg": float(aspect_deg),
        "aspect_sin": float(math.sin(math.radians(aspect_deg))),
        "aspect_cos": float(math.cos(math.radians(aspect_deg))),
        "riley_tri_m": float(riley_tri),
        "tpi_m": float(tpi),
    }


def de_martonne_aridity(precip_mm: float, temp_mean_c: float) -> float:
    """De Martonne (1926) Aridity Index: P / (T + 10) with physical lower bound on T+10."""
    return float(precip_mm) / max(1.0, float(temp_mean_c) + 10.0)


def fao_aridity_index(precip_mm: float, et0_mm: float) -> Optional[float]:
    """UNEP / Allen (1998) FAO-56 Aridity Index P / ET0."""
    if et0_mm is None or et0_mm <= 0.0:
        return None
    return float(precip_mm) / float(et0_mm)


def cmi_willmott(precip_mm: float, pet_mm: float) -> Optional[float]:
    """Willmott & Feddema (1992) Climatic Moisture Index bounded in [-1, 1] (matching CHELSA/TreeGOER CMI)."""
    if pet_mm is None or pet_mm <= 0.0 or precip_mm is None:
        return None
    p = float(precip_mm)
    pet = float(pet_mm)
    if p >= pet:
        return 1.0 - (pet / max(p, 1e-6))
    return (p / max(pet, 1e-6)) - 1.0


def standardized_niche_margin(
    site_val: Optional[float],
    q25: Optional[float],
    q50: Optional[float],
    q75: Optional[float],
    q05: Optional[float],
    q95: Optional[float],
    min_iqr: float = 1e-3,
) -> tuple[Optional[float], Optional[float], Optional[float]]:
    """Compute standardized species climate-niche margin (z_med), asymmetric tail distance, and within-IQR flag.

    z_med = (x - Q50) / max(Q75 - Q25, min_iqr)
    tail_exceed = max(0, (Q05 - x)/IQR, (x - Q95)/IQR)
    """
    if any(v is None or math.isnan(float(v)) for v in (site_val, q25, q50, q75, q05, q95)):
        return None, None, None
    x = float(site_val)
    iqr = max(float(q75) - float(q25), min_iqr)
    z_med = (x - float(q50)) / iqr
    low_exceed = (float(q05) - x) / iqr
    high_exceed = (x - float(q95)) / iqr
    tail_exceed = max(0.0, low_exceed, high_exceed)
    in_q05_q95 = 1.0 if float(q05) <= x <= float(q95) else 0.0
    return z_med, tail_exceed, in_q05_q95


def wilson_score_interval(successes: int, total: int, z: float = 1.95996398454) -> tuple[float, float]:
    """Exact Wilson (1927) binomial score confidence interval."""
    if total <= 0:
        return 0.0, 1.0
    p_hat = successes / total
    denom = 1.0 + (z * z) / total
    center = (p_hat + (z * z) / (2.0 * total)) / denom
    margin = (z * math.sqrt((p_hat * (1.0 - p_hat) + (z * z) / (4.0 * total)) / total)) / denom
    return max(0.0, center - margin), min(1.0, center + margin)


def mean_pairwise_discrepancy(values_a: Iterable[float], values_b: Iterable[float]) -> Optional[float]:
    """Normalized relative L1 difference |a - b| / max(|a|, |b|, 1e-6)."""
    pairs = list(zip(values_a, values_b))
    if not pairs:
        return None
    diffs = [abs(float(a) - float(b)) / max(abs(float(a)), abs(float(b)), 1e-6) for a, b in pairs]
    return sum(diffs) / len(diffs)


def fao56_et0_day_mm(
    lat_deg: float,
    doy: int,
    t_mean_c: float,
    t_max_c: float,
    t_min_c: float,
    rh_mean_pct: float,
    rs_mj_m2_day: float,
    u2_ms: float,
    elev_m: float = 0.0,
) -> float:
    """Allen et al. (1998) FAO-56 Penman-Monteith daily reference evapotranspiration (mm/day)."""
    lat_rad = math.radians(max(-66.5, min(66.5, float(lat_deg))))
    z = max(0.0, float(elev_m))
    p_kpa = 101.3 * (((293.0 - 0.0065 * z) / 293.0) ** 5.26)
    gamma = 0.000665 * p_kpa

    def _es(temp: float) -> float:
        return 0.6108 * math.exp((17.27 * temp) / (temp + 237.3))

    es = 0.5 * (_es(t_max_c) + _es(t_min_c))
    delta = (4098.0 * _es(t_mean_c)) / ((t_mean_c + 237.3) ** 2)
    ea = max(0.0, min(es, (max(5.0, min(100.0, float(rh_mean_pct))) / 100.0) * es))

    # Solar & net radiation (FAO-56 Eqs. 21-39)
    dr = 1.0 + 0.033 * math.cos(2.0 * math.pi * doy / 365.0)
    decl = 0.409 * math.sin((2.0 * math.pi * doy / 365.0) - 1.39)
    ws = math.acos(max(-1.0, min(1.0, -math.tan(lat_rad) * math.tan(decl))))
    ra = (
        (24.0 * 60.0 / math.pi)
        * 0.0820
        * dr
        * (ws * math.sin(lat_rad) * math.sin(decl) + math.cos(lat_rad) * math.cos(decl) * math.sin(ws))
    )
    rso = max((0.75 + 2e-5 * z) * ra, 1e-3)
    rs = max(0.0, float(rs_mj_m2_day))
    rns = 0.77 * rs

    tmax_k4 = (t_max_c + 273.16) ** 4
    tmin_k4 = (t_min_c + 273.16) ** 4
    rs_ratio = max(0.3, min(1.0, rs / rso))
    rnl = (
        4.903e-9
        * 0.5
        * (tmax_k4 + tmin_k4)
        * max(0.0, 0.34 - 0.14 * math.sqrt(ea))
        * (1.35 * rs_ratio - 0.35)
    )
    rn = rns - rnl

    u2 = max(0.1, float(u2_ms))
    num = 0.408 * delta * rn + gamma * (900.0 / (t_mean_c + 273.0)) * u2 * max(0.0, es - ea)
    den = delta + gamma * (1.0 + 0.34 * u2)
    return max(0.0, num / max(den, 1e-6))
