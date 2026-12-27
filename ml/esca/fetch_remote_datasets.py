"""Download and index verified Zenodo and Dryad datasets and TreeGOER envelopes."""

from __future__ import annotations

import csv
import hashlib
import json
import os
import re
from pathlib import Path
from typing import Any
from urllib.parse import quote, urlsplit

import pandas as pd
import requests

from ml.esca.config import (
    ARTIFACTS_DIR,
    DRYAD_RECORDS,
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

    file_entries = {f["key"]: f for f in meta.get("files", [])}
    local_paths: dict[str, Path] = {}
    for fname in spec["files"]:
        target = out_dir / fname
        entry = file_entries.get(fname)
        if entry is None:
            raise RuntimeError(f"Zenodo record {rec_id} does not contain {fname}")
        expected_size = int(entry["size"])
        checksum = str(entry.get("checksum", "")).lower()
        if ":" not in checksum:
            raise RuntimeError(f"Zenodo metadata has no supported checksum for {fname}")
        algorithm, expected_digest = checksum.split(":", 1)
        if algorithm not in {"md5", "sha256"} or not expected_digest:
            raise RuntimeError(f"Zenodo metadata has no supported checksum for {fname}")

        def file_matches(path: Path) -> bool:
            if not path.is_file() or path.stat().st_size != expected_size:
                return False
            h = hashlib.new(algorithm)
            with path.open("rb") as fh:
                for chunk in iter(lambda: fh.read(1024 * 1024), b""):
                    h.update(chunk)
            return h.hexdigest().lower() == expected_digest

        if file_matches(target):
            local_paths[fname] = target
            continue
        url = f"https://zenodo.org/api/records/{rec_id}/files/{fname}/content"
        tmp = out_dir / f"{fname}.part"
        try:
            with requests.get(url, stream=True, timeout=180) as r:
                r.raise_for_status()
                with tmp.open("wb") as fh:
                    for chunk in r.iter_content(chunk_size=1024 * 1024):
                        if chunk:
                            fh.write(chunk)
            if not file_matches(tmp):
                raise RuntimeError(f"Downloaded Zenodo file failed size/checksum verification: {fname}")
            tmp.replace(target)
        finally:
            if tmp.exists():
                tmp.unlink()
        local_paths[fname] = target
    return local_paths


def download_dryad_bundle(bundle_key: str) -> dict[str, Path]:
    """Download a version-pinned Dryad dataset using the official token-protected API."""
    ensure_directories()
    spec = DRYAD_RECORDS[bundle_key]
    doi = spec["doi"]
    doi_path = quote(f"doi:{doi}", safe="")
    api_root = "https://datadryad.org/api/v2"

    dataset_resp = requests.get(f"{api_root}/datasets/{doi_path}", timeout=30)
    dataset_resp.raise_for_status()
    dataset = dataset_resp.json()
    version_href = dataset.get("_links", {}).get("stash:version", {}).get("href")
    if not version_href:
        raise RuntimeError(f"Dryad dataset {doi} did not expose a current version link")
    version_resp = requests.get(f"https://datadryad.org{version_href}", timeout=30)
    version_resp.raise_for_status()
    version = version_resp.json()
    if int(version.get("versionNumber", -1)) != int(spec["version_number"]):
        raise RuntimeError(
            f"Dryad dataset {doi} version changed: expected {spec['version_number']}, "
            f"found {version.get('versionNumber')}"
        )
    files_href = version.get("_links", {}).get("stash:files", {}).get("href")
    if not files_href:
        raise RuntimeError(f"Dryad dataset {doi} version has no file listing")
    files_resp = requests.get(f"https://datadryad.org{files_href}", timeout=30)
    files_resp.raise_for_status()
    entries = files_resp.json().get("_embedded", {}).get("stash:files", [])
    entries_by_name = {str(entry.get("path")): entry for entry in entries}

    out_dir = REMOTE_CACHE_DIR / bundle_key
    out_dir.mkdir(parents=True, exist_ok=True)
    token = os.environ.get("DRYAD_API_TOKEN", "").strip()
    local_paths: dict[str, Path] = {}

    for fname in spec["files"]:
        entry = entries_by_name.get(fname)
        if entry is None:
            raise RuntimeError(f"Dryad dataset {doi} version {spec['version_number']} lacks {fname}")
        target = out_dir / fname
        expected_size = int(entry.get("size", -1))
        expected_digest = str(entry.get("digest", "")).lower()
        digest_type = str(entry.get("digestType", "")).lower()
        expected_sha256 = str(spec.get("sha256", {}).get(fname, "")).lower()

        def file_matches(path: Path) -> bool:
            if not path.is_file() or path.stat().st_size != expected_size:
                return False
            if not expected_digest or digest_type not in {"md5", "sha-256", "sha256"}:
                return False
            algorithm = "sha256" if digest_type in {"sha-256", "sha256"} else "md5"
            h = hashlib.new(algorithm)
            with path.open("rb") as fh:
                for chunk in iter(lambda: fh.read(1024 * 1024), b""):
                    h.update(chunk)
            if h.hexdigest().lower() != expected_digest:
                return False
            if expected_sha256:
                sha = hashlib.sha256()
                with path.open("rb") as fh:
                    for chunk in iter(lambda: fh.read(1024 * 1024), b""):
                        sha.update(chunk)
                if sha.hexdigest().lower() != expected_sha256:
                    return False
            return True

        if file_matches(target):
            local_paths[fname] = target
            continue
        if not token:
            raise RuntimeError(
                f"Dryad file download for {doi} requires DRYAD_API_TOKEN; "
                "public metadata and file checksums remain available without a token"
            )

        download_href = entry.get("_links", {}).get("stash:download", {}).get("href")
        if not download_href:
            raise RuntimeError(f"Dryad file metadata for {fname} has no download link")
        url = download_href if download_href.startswith("http") else f"https://datadryad.org{download_href}"
        parsed_url = urlsplit(url)
        if (
            parsed_url.scheme != "https"
            or parsed_url.hostname is None
            or not (parsed_url.hostname == "datadryad.org" or parsed_url.hostname.endswith(".datadryad.org"))
            or parsed_url.username is not None
            or parsed_url.password is not None
        ):
            raise RuntimeError("Dryad returned a download link outside its HTTPS domain")
        parsed_url = urlsplit(url)
        if (
            parsed_url.scheme != "https"
            or parsed_url.hostname is None
            or not (parsed_url.hostname == "datadryad.org" or parsed_url.hostname.endswith(".datadryad.org"))
            or parsed_url.username is not None
            or parsed_url.password is not None
        ):
            raise RuntimeError("Dryad returned a download link outside its HTTPS domain")
        tmp = target.with_name(target.name + ".part")
        try:
            with requests.get(
                url,
                headers={"Authorization": f"Bearer {token}"},
                stream=True,
                timeout=180,
            ) as response:
                response.raise_for_status()
                with tmp.open("wb") as fh:
                    for chunk in response.iter_content(chunk_size=1024 * 1024):
                        if chunk:
                            fh.write(chunk)
            if not file_matches(tmp):
                raise RuntimeError(f"Downloaded Dryad file failed size/digest verification: {fname}")
            tmp.replace(target)
        finally:
            if tmp.exists():
                tmp.unlink()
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


def treegoer_matched_catalog_names(catalog: list[dict[str, Any]]) -> set[str]:
    """Return only source-matched application-catalog names for taxonomy reconciliation."""
    return {
        normalize_binomial(profile.get("scientific_name"))
        for profile in catalog
        if profile.get("treegoer_matched")
    } - {""}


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
    datasets["indian_catalog"] = treegoer_matched_catalog_names(catalog)

    charles_files = download_dryad_bundle("charles_2018")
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
        key = "indian_catalog_matched_only" if ds_name == "indian_catalog" else ds_name
        coverage[key] = {
            "total_unique_binomials": len(sset),
            "treegoer_matched_count": matched,
            "match_rate": round(matched / len(sset), 4) if sset else 0.0,
        }
    catalog_profiles = json.loads(LOCAL_DATASETS["indian_catalog"].read_text(encoding="utf-8"))
    catalog_matched = sum(bool(sp.get("treegoer_matched")) for sp in catalog_profiles)
    coverage["indian_catalog_profile_coverage"] = {
        "total_profiles": len(catalog_profiles),
        "treegoer_matched_profiles": catalog_matched,
        "taxonomy_union_included_profiles": len(species_sets["indian_catalog"]),
        "match_rate": round(catalog_matched / len(catalog_profiles), 4) if catalog_profiles else 0.0,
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
