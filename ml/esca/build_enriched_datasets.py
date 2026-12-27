"""Build clean, enriched Parquet datasets across Stage 0 (EO) and Stages 1-4 (Survival)."""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any

import numpy as np
import pandas as pd

from ml.esca.config import ARTIFACTS_DIR, LOCAL_DATASETS, PROCESSED_DIR, ensure_directories, write_json
from ml.esca.fetch_remote_datasets import (
    build_treegoer_envelope_index,
    download_dryad_bundle,
    download_zenodo_bundle,
    normalize_binomial,
)
from ml.esca.geo_apis import (
    GeoApiCache,
    _coord_key,
    fetch_chelsa_climatology_batch,
    fetch_dem_stencil_batch,
    fetch_nasa_power_monthly_batch,
    fetch_soilgrids_batch,
    fetch_soilgrids_wcs_points,
    sample_planetary_computer_eo,
)
from ml.esca.terrain_climate_math import standardized_niche_margin

SOIL_FEATURES = ("phh2o", "clay", "sand", "soc", "cec", "bdod")


def build_stage0_dataset(cache: GeoApiCache) -> dict[str, Any]:
    """Enrich plantability_dataset.csv (9,935 points, 12 boxes) with live EO, SoilGrids, DEM, and climate."""
    ensure_directories()
    df = pd.read_csv(LOCAL_DATASETS["plantability_osm"])
    points = list(zip(df["lat"].astype(float), df["lng"].astype(float)))

    # 1. Planetary Computer STAC (ESA WorldCover 10m + JRC Water 30m + Copernicus DEM 30m 3x3)
    eo_rows = sample_planetary_computer_eo(points, cache=cache, include_dem=True)
    df_eo = pd.DataFrame(eo_rows)

    # 2. ISRIC SoilGrids v2.0 WCS GeoTIFF crops across the 12 Indian city boxes
    boxes = []
    for region, grp in df.groupby("region_name"):
        boxes.append((
            str(region),
            float(grp["lng"].min()),
            float(grp["lat"].min()),
            float(grp["lng"].max()),
            float(grp["lat"].max()),
        ))
    sg_rows = fetch_soilgrids_wcs_points(points, boxes, cache=cache)
    df_sg = pd.DataFrame(sg_rows)

    # 3. CHELSA v2.1 (1km) & NASA POWER 1995-2024 monthly climatology (deduplicated at ~0.1 deg grid cells)
    clim_coords = list(zip(df["lat"].round(1), df["lng"].round(1)))
    chelsa_map = fetch_chelsa_climatology_batch(clim_coords, cache=cache, decimals=1)
    power_map = fetch_nasa_power_monthly_batch(clim_coords, cache=cache, decimals=1)

    clim_records = []
    for lat, lon in clim_coords:
        ck = _coord_key(lat, lon, decimals=1)
        c = chelsa_map.get(ck, {})
        p = power_map.get(ck, {})
        t_c = c.get("clim_temp_mean_c")
        t_p = p.get("power_t2m_c")
        pr_c = c.get("clim_precip_annual_mm")
        pr_p = p.get("power_precip_annual_mm")
        clim_records.append({
            "clim_temp_mean_c": t_c,
            "clim_precip_annual_mm": pr_c,
            "clim_ai_fao": c.get("clim_ai_fao"),
            "clim_thermal_amplitude_c": c.get("clim_thermal_amplitude_c"),
            "power_t2m_c": t_p,
            "power_precip_annual_mm": pr_p,
            "clim_temp_diff_c": abs(t_c - t_p) if (t_c is not None and t_p is not None) else None,
            "clim_precip_rel_diff": (
                abs(pr_c - pr_p) / max(pr_c, pr_p, 1.0)
                if (pr_c is not None and pr_p is not None)
                else None
            ),
        })
    df_clim = pd.DataFrame(clim_records)

    out = pd.concat([df.reset_index(drop=True), df_eo, df_sg, df_clim], axis=1)

    # Derived strictly physical EO flags & conflict indicators (never predicting label from itself)
    wc = out["pc_wc_class"]
    jrc = out["pc_jrc_occurrence"]
    out["wc_is_builtup"] = (wc == 50).astype(float)
    out["wc_is_water"] = (wc == 80).astype(float)
    out["wc_is_vegetated"] = wc.isin([10, 20, 30, 40, 90, 95]).astype(float)
    out["wc_is_barren"] = (wc == 60).astype(float)
    out["soil_masked_flag"] = out["soil_phh2o_mean"].isna().astype(float)

    # Physical EO surface agreement indicator vs OSM label (for evaluation of DST conflict mass K)
    eo_plantable = (
        wc.isin([10, 20, 30, 40, 60, 90, 95])
        & (jrc.fillna(0) < 25)
    )
    eo_blocked = (wc.isin([50, 80])) | (jrc.fillna(0) >= 50)
    out["eo_independent_label"] = np.where(
        eo_plantable, 1, np.where(eo_blocked, 0, -1)
    )
    out["osm_eo_disagreement"] = np.where(
        out["eo_independent_label"] != -1,
        (out["eo_independent_label"] != out["plantableLabel"]).astype(int),
        -1,
    )

    out_path = PROCESSED_DIR / "stage0_eo_plantability.parquet"
    out.to_parquet(out_path, index=False)

    stats = {
        "rows": len(out),
        "regions": int(out["region_name"].nunique()),
        "plantable_positive_rate": round(float(out["plantableLabel"].mean()), 4),
        "eo_worldcover_coverage": round(float(out["pc_wc_class"].notna().mean()), 4),
        "jrc_gsw_coverage": round(float(out["pc_jrc_occurrence"].notna().mean()), 4),
        "cop_dem_coverage": round(float(out["pc_dem_elev_m"].notna().mean()), 4),
        "soilgrids_unmasked_rate": round(float(out["soil_phh2o_mean"].notna().mean()), 4),
        "osm_vs_eo_comparable_rows": int((out["osm_eo_disagreement"] != -1).sum()),
        "osm_vs_eo_disagreement_rate": round(
            float(out.loc[out["osm_eo_disagreement"] != -1, "osm_eo_disagreement"].mean()), 4
        ),
        "output_path": str(out_path),
    }
    return stats


def build_banin_enriched_dataset(cache: GeoApiCache) -> dict[str, Any]:
    """Enrich Banin et al. (2023) duration>0 cohorts with CHELSA, POWER, SoilGrids, DEM, EO, TreeGOER & traits."""
    ensure_directories()
    tg_path = PROCESSED_DIR / "treegoer_matched_envelopes.parquet"
    if not tg_path.exists():
        build_treegoer_envelope_index(cache=cache)
    df_tg = pd.read_parquet(tg_path)

    raw = pd.read_csv(LOCAL_DATASETS["banin_survival"], low_memory=False)
    df = raw[raw["duration_months"] > 0].copy().reset_index(drop=True)
    df["species_canonical"] = df["species_full"].map(normalize_binomial)
    df["site_key"] = [
        _coord_key(lat, lon, decimals=4) for lat, lon in zip(df["lat_dec"], df["lon_dec"])
    ]
    df["site_id"] = pd.factorize(df["site_key"])[0]

    unique_sites = df[["site_key", "lat_dec", "lon_dec"]].drop_duplicates().reset_index(drop=True)
    site_coords = list(zip(unique_sites["lat_dec"].astype(float), unique_sites["lon_dec"].astype(float)))

    # Fetch live environmental datasets for all 112 sites
    chelsa_map = fetch_chelsa_climatology_batch(site_coords, cache=cache, decimals=2)
    power_map = fetch_nasa_power_monthly_batch(site_coords, cache=cache, decimals=2)
    sg_map = fetch_soilgrids_batch(site_coords, cache=cache, decimals=4)
    dem_map = fetch_dem_stencil_batch(site_coords, cache=cache, decimals=4)
    pc_rows = sample_planetary_computer_eo(site_coords, cache=cache, include_dem=True)

    site_records = []
    for pos, row in unique_sites.iterrows():
        lat = float(row["lat_dec"])
        lon = float(row["lon_dec"])
        k2 = _coord_key(lat, lon, decimals=2)
        k4 = _coord_key(lat, lon, decimals=4)
        c = chelsa_map.get(k2, {})
        p = power_map.get(k2, {})
        sg = sg_map.get(k4, {})
        dm = dem_map.get(k4, {})
        pc = pc_rows[pos]

        # Prefer Copernicus DEM 30m stencil when Planetary Computer returned it, else Open-Meteo 90m stencil
        elev_m = pc.get("pc_dem_elev_m") if pc.get("pc_dem_elev_m") is not None else dm.get("elevation_m")
        slope_deg = pc.get("pc_dem_slope_deg") if pc.get("pc_dem_slope_deg") is not None else dm.get("horn_slope_deg")
        tri_m = pc.get("pc_dem_tri_m") if pc.get("pc_dem_tri_m") is not None else dm.get("riley_tri_m")
        tpi_m = pc.get("pc_dem_tpi_m") if pc.get("pc_dem_tpi_m") is not None else dm.get("tpi_m")
        asp_sin = pc.get("pc_dem_aspect_sin") if pc.get("pc_dem_aspect_sin") is not None else dm.get("aspect_sin")
        asp_cos = pc.get("pc_dem_aspect_cos") if pc.get("pc_dem_aspect_cos") is not None else dm.get("aspect_cos")

        rec: dict[str, Any] = {
            "site_key": row["site_key"],
            "dem_elev_m": elev_m,
            "dem_slope_deg": slope_deg,
            "dem_tri_m": tri_m,
            "dem_tpi_m": tpi_m,
            "dem_aspect_sin": asp_sin,
            "dem_aspect_cos": asp_cos,
            "pc_wc_class": pc.get("pc_wc_class"),
            "pc_jrc_occurrence": pc.get("pc_jrc_occurrence"),
        }
        rec.update({k: v for k, v in c.items() if k != "error"})
        rec.update({k: v for k, v in p.items() if k != "error"})
        rec.update({k: v for k, v in sg.items() if k != "error"})
        site_records.append(rec)

    df_sites = pd.DataFrame(site_records)
    df = df.merge(df_sites, on="site_key", how="left")

    # Merge Anamalai functional traits where binomial matches (README: seed_size S=<1cm, M=1-3cm, L=>3cm)
    ana = pd.read_csv(LOCAL_DATASETS["anamalai_traits"], low_memory=False)
    ana["species_canonical"] = ana["Accept_name_WFO"].map(normalize_binomial)
    ana["Wden_final"] = pd.to_numeric(ana["Wden_final"], errors="coerce")
    ana["ad_ht"] = pd.to_numeric(ana["ad_ht"], errors="coerce")
    seed_ord = {"S": 1.0, "M": 2.0, "L": 3.0}
    ana["seed_size"] = ana["seed_size"].astype(str).str.strip().str.upper().map(seed_ord)
    ana_sub = (
        ana[ana["species_canonical"] != ""]
        .groupby("species_canonical", as_index=False)
        .agg({"Wden_final": "mean", "seed_size": "mean", "ad_ht": "mean", "Habit": "first"})
        .rename(columns={
            "Wden_final": "ana_wd_mean",
            "seed_size": "ana_seed_size",
            "ad_ht": "ana_ad_ht_m",
            "Habit": "ana_habit",
        })
    )
    df = df.merge(ana_sub, on="species_canonical", how="left")

    # Merge TreeGOER species niche envelopes
    df = df.merge(df_tg, left_on="species_canonical", right_on="query_species", how="left")
    df["treegoer_matched"] = df["treegoer_matched"].fillna(False).astype(bool)

    # Compute mechanistic (site, species) climatic niche margins & historical extreme exceedances
    margin_specs = [
        ("bio01", "clim_temp_mean_c"),
        ("bio05", "clim_temp_warmest_max_c"),
        ("bio06", "clim_temp_coldest_min_c"),
        ("bio07", "clim_thermal_amplitude_c"),
        ("bio12", "clim_precip_annual_mm"),
        ("bio15", "clim_precip_seasonality_cv"),
        ("bio17", "clim_precip_driest_quarter_mm"),
        ("bio18", "clim_precip_warmest_quarter_mm"),
    ]
    tail_cols = []
    for bio_var, site_col in margin_specs:
        z_vals, tail_vals, in_vals = [], [], []
        for s_val, q25, q50, q75, q05, q95 in zip(
            df[site_col],
            df.get(f"{bio_var}_q25"),
            df.get(f"{bio_var}_q50"),
            df.get(f"{bio_var}_q75"),
            df.get(f"{bio_var}_q05"),
            df.get(f"{bio_var}_q95"),
        ):
            z, t, inside = standardized_niche_margin(s_val, q25, q50, q75, q05, q95)
            z_vals.append(z)
            tail_vals.append(t)
            in_vals.append(inside)
        df[f"niche_z_{bio_var}"] = z_vals
        df[f"niche_tail_{bio_var}"] = tail_vals
        df[f"niche_in90_{bio_var}"] = in_vals
        tail_cols.append(f"niche_tail_{bio_var}")

    # Historical extreme-year stress exceedance (observed P90 hot yr + P10 dry yr vs TreeGOER limits)
    p90_heat_stress = []
    p10_dry_stress = []
    cmi_tail = []
    cmi_p10_tail = []
    for t90, q25_t, q75_t, q05_t, q95_t, p10, q25_p, q75_p, q05_p, q95_p, cmi_val, cmi10, c_q05, c_q95 in zip(
        df["power_p90_tmax_warmest_c"], df["bio05_q25"], df["bio05_q75"], df["bio05_q05"], df["bio05_q95"],
        df["power_p10_precip_mm"], df["bio12_q25"], df["bio12_q75"], df["bio12_q05"], df["bio12_q95"],
        df["clim_cmi"], df["power_p10_cmi"], df["cmi_q05"], df["cmi_q95"],
    ):
        iqr_t = max((float(q75_t) - float(q25_t)) if pd.notna(q75_t) and pd.notna(q25_t) else 1.0, 0.5)
        iqr_p = max((float(q75_p) - float(q25_p)) if pd.notna(q75_p) and pd.notna(q25_p) else 200.0, 50.0)
        p90_heat_stress.append(
            max(0.0, (float(t90) - float(q95_t)) / iqr_t) if pd.notna(t90) and pd.notna(q95_t) else None
        )
        p10_dry_stress.append(
            max(0.0, (float(q05_p) - float(p10)) / iqr_p) if pd.notna(p10) and pd.notna(q05_p) else None
        )
        cmi_span = max((float(c_q95) - float(c_q05)) if pd.notna(c_q95) and pd.notna(c_q05) else 0.3, 0.05)
        cmi_tail.append(
            max(0.0, (float(c_q05) - float(cmi_val)) / cmi_span, (float(cmi_val) - float(c_q95)) / cmi_span)
            if pd.notna(cmi_val) and pd.notna(c_q05) and pd.notna(c_q95)
            else None
        )
        cmi_p10_tail.append(
            max(0.0, (float(c_q05) - float(cmi10)) / cmi_span)
            if pd.notna(cmi10) and pd.notna(c_q05)
            else None
        )

    df["extreme_p90_heat_exceed"] = p90_heat_stress
    df["extreme_p10_dry_exceed"] = p10_dry_stress
    df["niche_tail_cmi"] = cmi_tail
    df["extreme_p10_cmi_exceed"] = cmi_p10_tail
    df["niche_max_tail_exceed"] = df[tail_cols + ["niche_tail_cmi"]].max(axis=1)

    # Clean biological target & exposure variables (survival_per preserves exact unrounded Banin cohort rates)
    eff_mon = df["number_monitored"].fillna(df["number_alive"] + df["number_dead"])
    df["n_monitored"] = pd.to_numeric(eff_mon, errors="coerce").clip(lower=1.0)
    df["n_alive"] = pd.to_numeric(df["number_alive"], errors="coerce").clip(lower=0.0)
    surv_from_pct = pd.to_numeric(df["survival_per"], errors="coerce") / 100.0
    surv_fallback = df["n_alive"] / df["n_monitored"]
    df["survival_prop"] = np.clip(surv_from_pct.fillna(surv_fallback), 0.0, 1.0)
    df["log_duration_months"] = np.log1p(df["duration_months"].astype(float))
    df["is_n_fixing_family"] = (df["family"].astype(str).str.lower() == "fabaceae").astype(int)

    out_path = PROCESSED_DIR / "banin_enriched_cohorts.parquet"
    df.to_parquet(out_path, index=False)

    missing_rates = {
        c: round(float(df[c].isna().mean()), 4)
        for c in (
            "clim_temp_mean_c", "clim_precip_annual_mm", "clim_ai_fao",
            "power_t2m_c", "power_et0_annual_mm", "dem_elev_m", "dem_slope_deg",
            "soil_phh2o_mean", "soil_clay_mean", "soil_soc_mean",
            "niche_z_bio01", "niche_z_bio12", "niche_tail_cmi",
            "extreme_p90_heat_exceed", "ana_seed_size",
        )
        if c in df.columns
    }
    named_species = df["species_canonical"].fillna("").astype(str).str.strip()
    return {
        "rows": len(df),
        "unique_sites": int(df["site_key"].nunique()),
        "unique_studies": int(df["study"].nunique()),
        "unique_countries": int(df["country"].nunique()),
        "unique_species": int(named_species[named_species != ""].nunique()),
        "unresolved_or_empty_species_rows": int((named_species == "").sum()),
        "treegoer_row_match_rate": round(float(df["treegoer_matched"].mean()), 4),
        "soilgrids_row_coverage": round(float(df["soil_phh2o_mean"].notna().mean()), 4),
        "chelsa_row_coverage": round(float(df["clim_temp_mean_c"].notna().mean()), 4),
        "power_row_coverage": round(float(df["power_t2m_c"].notna().mean()), 4),
        "dem_row_coverage": round(float(df["dem_slope_deg"].notna().mean()), 4),
        "feature_missing_rates": missing_rates,
        "output_path": str(out_path),
    }


def build_auxiliary_enriched_benchmarks(cache: GeoApiCache) -> dict[str, Any]:
    """Prepare ForestInnov, Western Ghats + Anamalai, Charles 2018, and Acacia koa benchmarks."""
    ensure_directories()
    df_tg = pd.read_parquet(PROCESSED_DIR / "treegoer_matched_envelopes.parquet")
    summary: dict[str, Any] = {}

    # 1. ForestInnov (Cote d'Ivoire, 21,608 seedlings across 49 plots, 15 species; French decimal commas)
    fi = pd.read_csv(LOCAL_DATASETS["forestinnov"], sep=";", decimal=",", low_memory=False)
    fi["species_canonical"] = [
        normalize_binomial(f"{g} {s}") for g, s in zip(fi["genus"].fillna(""), fi["species"].fillna(""))
    ]
    fi = fi.merge(df_tg, left_on="species_canonical", right_on="query_species", how="left")
    fi["treegoer_matched"] = fi["treegoer_matched"].fillna(False).astype(bool)
    fi_out = PROCESSED_DIR / "forestinnov_enriched.parquet"
    fi.to_parquet(fi_out, index=False)
    summary["forestinnov"] = {
        "rows": len(fi),
        "plots": int(fi["plot"].nunique()),
        "species": int(fi["species_canonical"].nunique()),
        "survival_rate": round(float(fi["Statut"].mean()), 4),
        "treegoer_row_match_rate": round(float(fi["treegoer_matched"].mean()), 4),
        "path": str(fi_out),
    }

    # 2. Western Ghats (5,379 saplings) + Anamalai Traits + TreeGOER
    wg = pd.read_csv(LOCAL_DATASETS["western_ghats_survival"], low_memory=False)
    wg["species_canonical"] = wg["scientificName"].map(normalize_binomial)
    ana = pd.read_csv(LOCAL_DATASETS["anamalai_traits"], low_memory=False)
    ana["species_canonical"] = ana["Accept_name_WFO"].map(normalize_binomial)
    ana["Wden_final"] = pd.to_numeric(ana["Wden_final"], errors="coerce")
    ana["ad_ht"] = pd.to_numeric(ana["ad_ht"], errors="coerce")
    ana["seed_size"] = ana["seed_size"].astype(str).str.strip().str.upper().map({"S": 1.0, "M": 2.0, "L": 3.0})
    ana_sub = (
        ana[ana["species_canonical"] != ""]
        .groupby("species_canonical", as_index=False)
        .agg({"Wden_final": "mean", "seed_size": "mean", "ad_ht": "mean", "Habit": "first"})
    )
    wg = wg.merge(ana_sub, on="species_canonical", how="left")
    wg = wg.merge(df_tg, left_on="species_canonical", right_on="query_species", how="left")
    wg["treegoer_matched"] = wg["treegoer_matched"].fillna(False).astype(bool)
    wg_out = PROCESSED_DIR / "western_ghats_enriched.parquet"
    wg.to_parquet(wg_out, index=False)
    summary["western_ghats"] = {
        "rows": len(wg),
        "plots": int(wg["plot"].nunique()),
        "species": int(wg["species_canonical"].nunique()),
        "month12_valid": int(wg["month12"].notna().sum()),
        "month24_valid": int(wg["month24"].notna().sum()),
        "anamalai_trait_row_match": round(float(wg["Wden_final"].notna().mean()), 4),
        "treegoer_row_match_rate": round(float(wg["treegoer_matched"].mean()), 4),
        "path": str(wg_out),
    }

    # 3. Charles et al. 2018 (Dryad 10.5061/dryad.t1rv6, version 1)
    ch_files = download_dryad_bundle("charles_2018")
    ch = pd.read_csv(ch_files["Charles_et_al_data_JAPPL-2017-00852.csv"], low_memory=False)
    ch_tr = pd.read_csv(ch_files["Charles_et_al_trait_data_JAPPL-2017-00852.csv"], low_memory=False)
    ch_merged = ch.merge(ch_tr, on="species", how="left")
    ch_out = PROCESSED_DIR / "charles_2018_enriched.parquet"
    ch_tr_out = PROCESSED_DIR / "charles_2018_traits.parquet"
    ch_merged.to_parquet(ch_out, index=False)
    ch_tr.to_parquet(ch_tr_out, index=False)
    summary["charles_2018"] = {
        "rows": len(ch_merged),
        "cols": list(ch_merged.columns),
        "trait_rows": len(ch_tr),
        "trait_match_rate": round(float(ch_merged["Seed mass"].notna().mean()), 4),
        "path": str(ch_out),
    }

    # 4. Acacia koa (Zenodo 25217466)
    koa_files = download_zenodo_bundle("acacia_koa")
    ak_surv = pd.read_csv(koa_files["AK_SURV.csv"], low_memory=False)
    ak_geo = pd.read_csv(koa_files["AK_PLT_GEO.csv"], low_memory=False)
    ak_out = PROCESSED_DIR / "acacia_koa_surv.parquet"
    ak_geo_out = PROCESSED_DIR / "acacia_koa_geo.parquet"
    ak_surv.to_parquet(ak_out, index=False)
    ak_geo.to_parquet(ak_geo_out, index=False)
    summary["acacia_koa"] = {
        "surv_rows": len(ak_surv),
        "surv_cols": list(ak_surv.columns),
        "geo_rows": len(ak_geo),
        "geo_cols": list(ak_geo.columns),
        "path": str(ak_out),
    }

    return summary


def run_all_ingestion() -> dict[str, Any]:
    cache = GeoApiCache()
    tax_rep_path = ARTIFACTS_DIR / "taxonomic_reconciliation_report.json"
    tg_path = PROCESSED_DIR / "treegoer_matched_envelopes.parquet"
    if tax_rep_path.exists() and tg_path.exists():
        tax_report = json.loads(tax_rep_path.read_text(encoding="utf-8"))
    else:
        tax_report = build_treegoer_envelope_index(cache=cache)
    print("Taxonomic envelopes ready:", tax_report["total_matched_to_treegoer"], flush=True)
    stage0_stats = build_stage0_dataset(cache=cache)
    print("Stage 0 EO dataset built:", stage0_stats["rows"], flush=True)
    banin_stats = build_banin_enriched_dataset(cache=cache)
    print("Banin enriched cohorts built:", banin_stats["rows"], flush=True)
    aux_stats = build_auxiliary_enriched_benchmarks(cache=cache)
    print("Auxiliary benchmarks built:", list(aux_stats.keys()), flush=True)
    report = {
        "taxonomic_reconciliation": tax_report,
        "stage0_eo_plantability": stage0_stats,
        "banin_enriched_cohorts": banin_stats,
        "auxiliary_benchmarks": aux_stats,
    }
    write_json(ARTIFACTS_DIR / "data_ingestion_audit.json", report)
    return report


if __name__ == "__main__":
    res = run_all_ingestion()
    print(json.dumps(res, indent=2))
