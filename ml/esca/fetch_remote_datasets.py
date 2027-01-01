"""Download and index open-access Zenodo ecological datasets and TreeGOER envelopes."""

from __future__ import annotations

import csv
import json
import re
from pathlib import Path
from typing import Any

import pandas as pd
import requests

from ml.esca.config import (
    ARTIFACTS_DIR,
    LOCAL_DATASETS,
    PROCESSED_DIR,
    REMOTE_CACHE_DIR,
    ZENODO_RECORDS,
    compute_sha256,
    ensure_directories,
    write_json,
)
from ml.esca.geo_apis import GeoApiCache, gbif_species_match_batch

TARGET_BIOCLIM_VARS = ("bio01", "bio04", "bio05", "bio06", "bio07", "bio12", "bio15", "bio17", "bio18")


def download_zenodo_bundle(bundle_key: str) -> dict[str, Path]:
    """Download declared files for a Zenodo record idempotently using size verification."""
    ensure_directories()
    spec = ZENODO_RECORDS[bundle_key]
    rec_id = spec["record_id"]
    out_dir = REMOTE_CACHE_DIR / bundle_key
    out_dir.mkdir(parents=True, exist_ok=True)

    meta_path = out_dir / "record_meta.json"
    if meta_path.exists():
        meta = json.loads(meta_path.read_text(encoding="utf-8"))
    else:
        resp = requests.get(f"https://zenodo.org/api/records/{rec_id}", timeout=30)
        resp.raise_for_status()
        meta = resp.json()
        meta_path.write_text(json.dumps(meta, indent=2), encoding="utf-8")

    file_sizes = {f["key"]: int(f["size"]) for f in meta.get("files", [])}
    local_paths: dict[str, Path] = {}
    for fname in spec["files"]:
        target = out_dir / fname
        expected_size = file_sizes.get(fname)
        if target.exists() and (expected_size is None or target.stat().st_size == expected_size):
            local_paths[fname] = target
            continue
        url = f"https://zenodo.org/api/records/{rec_id}/files/{fname}/content"
        tmp = out_dir / f"{fname}.part"
        with requests.get(url, stream=True, timeout=180) as r:
            r.raise_for_status()
            with tmp.open("wb") as fh:
                for chunk in r.iter_content(chunk_size=1024 * 1024):
                    if chunk:
                        fh.write(chunk)
        tmp.replace(target)
        local_paths[fname] = target
    return local_paths


def normalize_binomial(raw: Any) -> str:
    """Extract canonical Genus species token without author citations when possible."""
    if raw is None or pd.isna(raw):
        return ""
    s = str(raw).replace("_", " ").strip()
    s = re.sub(r"\s+", " ", s)
    parts = s.split(" ")
    if len(parts) >= 2 and parts[0][:1].isalpha() and parts[1][:1].isalpha():
        g = parts[0].capitalize()
        sp = parts[1].lower()
        if sp in {"sp", "sp.", "spp", "spp.", "cf", "cf.", "aff", "aff.", "var.", "subsp."}:
            return ""
        if re.match(r"^sp\d+$", sp):
            return ""
        return f"{g} {sp}"
    return s


def collect_project_species_lists() -> dict[str, set[str]]:
    """Gather all unique species names across verified local & remote ecological cohorts."""
    datasets: dict[str, set[str]] = {}

    banin = pd.read_csv(LOCAL_DATASETS["banin_survival"], low_memory=False)
    banin_pos = banin[banin["duration_months"] > 0]
    datasets["banin"] = {normalize_binomial(s) for s in banin_pos["species_full"].dropna()} - {""}

    fi = pd.read_csv(LOCAL_DATASETS["forestinnov"], sep=";", low_memory=False)
    datasets["forestinnov"] = {
        normalize_binomial(f"{g} {s}") for g, s in zip(fi["genus"].fillna(""), fi["species"].fillna(""))
    } - {""}

    wg = pd.read_csv(LOCAL_DATASETS["western_ghats_survival"], low_memory=False)
    datasets["western_ghats"] = {normalize_binomial(s) for s in wg["scientificName"].dropna()} - {""}

    ana = pd.read_csv(LOCAL_DATASETS["anamalai_traits"], low_memory=False)
    datasets["anamalai"] = (
        {normalize_binomial(s) for s in ana["Accept_name_WFO"].dropna()}
        | {normalize_binomial(s) for s in ana["spec_name_ORIG"].dropna()}
    ) - {""}

    eh = pd.read_csv(LOCAL_DATASETS["eastern_himalaya_km"], low_memory=False)
    datasets["eastern_himalaya"] = {normalize_binomial(s) for s in eh["Species"].dropna()} - {""}

    seb = pd.read_csv(LOCAL_DATASETS["sebangau_summary"], low_memory=False)
    datasets["sebangau"] = {normalize_binomial(s) for s in seb["species_latin"].dropna()} - {""}

    catalog = json.loads(LOCAL_DATASETS["indian_catalog"].read_text(encoding="utf-8"))
    datasets["indian_catalog"] = {normalize_binomial(sp.get("scientific_name")) for sp in catalog} - {""}

    charles_files = download_zenodo_bundle("charles_2018")
    ch_df = pd.read_csv(charles_files["Charles_et_al_data_JAPPL-2017-00852.csv"], low_memory=False)
    sp_col = next((c for c in ch_df.columns if "species" in c.lower()), None)
    datasets["charles_2018"] = (
        {normalize_binomial(s) for s in ch_df[sp_col].dropna()} - {""} if sp_col else set()
    )
    datasets["acacia_koa"] = {"Acacia koa"}
    return datasets


def build_treegoer_envelope_index(cache: GeoApiCache | None = None) -> dict[str, Any]:
    """Stream TreeGOER text tables and index climate-niche envelopes for all matched project species."""
    ensure_directories()
    tg_files = download_zenodo_bundle("treegoer")
    species_sets = collect_project_species_lists()
    all_raw_names = set().union(*species_sets.values())

    # 1. Load TreeGOER_Taxonomy mapping both input Species & WFO scientificFinal
    tax_path = tg_files["TreeGOER_Taxonomy.txt"]
    tg_lookup: dict[str, str] = {}
    with tax_path.open("r", encoding="utf-8", errors="replace", newline="") as f:
        reader = csv.DictReader(f, delimiter="|")
        for row in reader:
            sp_key = row.get("Species", "").strip()
            sci_final = normalize_binomial(row.get("scientificFinal", ""))
            sp_norm = normalize_binomial(sp_key)
            if sp_norm:
                tg_lookup.setdefault(sp_norm, sp_key)
            if sci_final:
                tg_lookup.setdefault(sci_final, sp_key)

    # 2. Match raw species -> TreeGOER key (direct, then GBIF accepted binomial fallback)
    raw_to_tg: dict[str, str] = {}
    unmatched_initially = []
    for sp in sorted(all_raw_names):
        if sp in tg_lookup:
            raw_to_tg[sp] = tg_lookup[sp]
        else:
            unmatched_initially.append(sp)

    cache_obj = cache or GeoApiCache()
    if unmatched_initially:
        gbif_res = gbif_species_match_batch(unmatched_initially, cache_obj)
        for sp, info in gbif_res.items():
            cand = normalize_binomial(info.get("gbif_species") or info.get("gbif_canonical_name") or "")
            if cand and cand in tg_lookup:
                raw_to_tg[sp] = tg_lookup[cand]

    target_tg_keys = set(raw_to_tg.values())

    # 3. Extract CMI & Tmo10 envelopes for matched TreeGOER species keys
    tg_records: dict[str, dict[str, Any]] = {k: {"treegoer_species": k} for k in target_tg_keys}

    with tg_files["TreeGOER_CMI_2024.txt"].open("r", encoding="utf-8", errors="replace", newline="") as f:
        for row in csv.DictReader(f, delimiter="|"):
            sp = row.get("species", "").strip()
            if sp in tg_records:
                tg_records[sp]["cmi_n"] = _safe_int(row.get("n"))
                tg_records[sp]["cmi_q05"] = _safe_float(row.get("Q05"))
                tg_records[sp]["cmi_q95"] = _safe_float(row.get("Q95"))

    with tg_files["TreeGOER_Tmo10_2024.txt"].open("r", encoding="utf-8", errors="replace", newline="") as f:
        for row in csv.DictReader(f, delimiter="|"):
            sp = row.get("species", "").strip()
            if sp in tg_records:
                tg_records[sp]["tmo10_q05"] = _safe_float(row.get("Q05"))
                tg_records[sp]["tmo10_q95"] = _safe_float(row.get("Q95"))

    # 4. Stream TreeGOER_CHELSA.txt (199 MB) once, keeping matched species & target bioclim variables
    target_vars = set(TARGET_BIOCLIM_VARS)
    with tg_files["TreeGOER_CHELSA.txt"].open("r", encoding="utf-8", errors="replace", newline="") as f:
        for row in csv.DictReader(f, delimiter="|"):
            sp = row.get("species", "").strip()
            if sp not in tg_records:
                continue
            var = row.get("var", "").strip()
            if var not in target_vars:
                continue
            rec = tg_records[sp]
            rec[f"{var}_n"] = _safe_int(row.get("n"))
            rec[f"{var}_min"] = _safe_float(row.get("MIN"))
            rec[f"{var}_q25"] = _safe_float(row.get("QRT1"))
            rec[f"{var}_q50"] = _safe_float(row.get("MEDIAN"))
            rec[f"{var}_mean"] = _safe_float(row.get("MEAN"))
            rec[f"{var}_q75"] = _safe_float(row.get("QRT3"))
            rec[f"{var}_max"] = _safe_float(row.get("MAX"))
            rec[f"{var}_q05"] = _safe_float(row.get("Q05"))
            rec[f"{var}_q95"] = _safe_float(row.get("Q95"))
            rec[f"{var}_breadth_pct"] = _safe_float(row.get("breadthPercentage"))

    # Map every project binomial -> envelope record
    rows_out = []
    for raw_sp in sorted(all_raw_names):
        tg_key = raw_to_tg.get(raw_sp)
        row = {"query_species": raw_sp, "treegoer_matched": tg_key is not None}
        if tg_key and tg_key in tg_records:
            row.update(tg_records[tg_key])
        rows_out.append(row)

    df_env = pd.DataFrame(rows_out)
    env_path = PROCESSED_DIR / "treegoer_matched_envelopes.parquet"
    df_env.to_parquet(env_path, index=False)

    # Also ensure Acacia koa files downloaded & verified
    koa_files = download_zenodo_bundle("acacia_koa")

    coverage = {}
    for ds_name, sset in species_sets.items():
        matched = sum(1 for sp in sset if sp in raw_to_tg)
        coverage[ds_name] = {
            "total_unique_binomials": len(sset),
            "treegoer_matched_count": matched,
            "match_rate": round(matched / len(sset), 4) if sset else 0.0,
        }

    report = {
        "treegoer_index_path": str(env_path),
        "total_unique_project_binomials": len(all_raw_names),
        "total_matched_to_treegoer": len(raw_to_tg),
        "overall_match_rate": round(len(raw_to_tg) / max(1, len(all_raw_names)), 4),
        "dataset_match_coverage": coverage,
        "remote_checksums": {
            k: compute_sha256(p)
            for bundle in (tg_files, {"AK_SURV.csv": koa_files["AK_SURV.csv"]})
            for k, p in bundle.items()
            if p.stat().st_size < 15_000_000
        },
    }
    write_json(ARTIFACTS_DIR / "taxonomic_reconciliation_report.json", report)
    return report


def _safe_float(val: Any) -> float | None:
    if val is None or str(val).strip() == "":
        return None
    try:
        return float(val)
    except ValueError:
        return None


def _safe_int(val: Any) -> int | None:
    if val is None or str(val).strip() == "":
        return None
    try:
        return int(float(val))
    except ValueError:
        return None


if __name__ == "__main__":
    summary = build_treegoer_envelope_index()
    print(json.dumps(summary, indent=2))
