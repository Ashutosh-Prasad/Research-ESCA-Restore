"""Reconcile Indian plantation catalogs (plants.json & indian_plantation_species_catalog.json) with empirical TreeGOER envelopes."""

from __future__ import annotations

import csv
import json
from pathlib import Path
from typing import Any

from ml.esca.config import ARTIFACTS_DIR, LOCAL_DATASETS, PROJECT_ROOT
from ml.esca.fetch_remote_datasets import download_zenodo_bundle, normalize_binomial
from ml.esca.geo_apis import GeoApiCache, gbif_species_match_batch

PLANTS_JSON_PATH = PROJECT_ROOT / "src" / "main" / "resources" / "plants.json"
INDIAN_CATALOG_PATH = LOCAL_DATASETS["indian_catalog"]
INDIAN_CATALOG_CSV_PATH = INDIAN_CATALOG_PATH.with_suffix(".csv")


def _sync_catalog_csv(catalog: list[dict[str, Any]]) -> None:
    """Keep the CSV export aligned with the JSON catalog's climate envelopes."""
    with INDIAN_CATALOG_CSV_PATH.open("r", encoding="utf-8-sig", newline="") as fh:
        reader = csv.DictReader(fh)
        fieldnames = list(reader.fieldnames or [])
        rows = list(reader)

    by_name = {str(row.get("scientific_name", "")): row for row in rows}
    if len(by_name) != len(rows) or set(by_name) != {str(row["scientific_name"]) for row in catalog}:
        raise ValueError("Plant catalog JSON and CSV must contain the same unique scientific names")

    for column in ("treegoer_matched", "envelope_provenance"):
        if column not in fieldnames:
            fieldnames.append(column)
    for item in catalog:
        row = by_name[str(item["scientific_name"])]
        for key in ("min_temperature", "max_temperature", "min_rainfall", "max_rainfall"):
            row[key] = str(item[key])
        row["treegoer_matched"] = str(bool(item.get("treegoer_matched", False))).lower()
        row["envelope_provenance"] = str(item.get("envelope_provenance", ""))

    temporary = INDIAN_CATALOG_CSV_PATH.with_suffix(".csv.tmp")
    with temporary.open("w", encoding="utf-8", newline="") as fh:
        writer = csv.DictWriter(fh, fieldnames=fieldnames, extrasaction="ignore")
        writer.writeheader()
        writer.writerows(rows)
    temporary.replace(INDIAN_CATALOG_CSV_PATH)

# Standard unambiguous botanical binomials for all 42 plants.json entries
PLANTS_COMMON_TO_BINOMIAL: dict[str, tuple[str, bool]] = {
    # (botanical_name, is_woody_tree_or_palm_bamboo)
    "Mango": ("Mangifera indica", True),
    "Coconut": ("Cocos nucifera", True),
    "Teak": ("Tectona grandis", True),
    "Bamboo": ("Bambusa bambos", True),
    "Eucalyptus": ("Eucalyptus tereticornis", True),
    "Neem": ("Azadirachta indica", True),
    "Cashew": ("Anacardium occidentale", True),
    "Jackfruit": ("Artocarpus heterophyllus", True),
    "Moringa": ("Moringa oleifera", True),
    "Casuarina": ("Casuarina equisetifolia", True),
    "Guava": ("Psidium guajava", True),
    "Banana": ("Musa acuminata", False),       # herbaceous perennial (non-TreeGOER)
    "Pineapple": ("Ananas comosus", False),     # terrestrial bromeliad (non-TreeGOER)
    "Papaya": ("Carica papaya", True),
    "Lemon": ("Citrus aurantiifolia", True),
    "Arecanut": ("Areca catechu", True),
    "Tamarind": ("Tamarindus indica", True),
    "Acacia": ("Acacia nilotica", True),
    "Mahogany": ("Swietenia mahagoni", True),
    "Rubber": ("Hevea brasiliensis", True),
    "Pomegranate": ("Punica granatum", True),
    "Sapota": ("Manilkara zapota", True),
    "DatePalm": ("Phoenix dactylifera", True),
    "Khejri": ("Prosopis cineraria", True),
    "Rohida": ("Tecomella undulata", True),
    "Shisham": ("Dalbergia sissoo", True),
    "Sal": ("Shorea robusta", True),
    "RedSanders": ("Pterocarpus santalinus", True),
    "Mahua": ("Madhuca longifolia", True),
    "Arjuna": ("Terminalia arjuna", True),
    "Haritaki": ("Terminalia chebula", True),
    "Baheda": ("Terminalia bellirica", True),
    "Karanj": ("Pongamia pinnata", True),
    "Siris": ("Albizia lebbeck", True),
    "Palash": ("Butea monosperma", True),
    "MalabarNeem": ("Melia dubia", True),
    "Jamun": ("Syzygium cumini", True),
    "Aonla": ("Phyllanthus emblica", True),
    "Sundari": ("Heritiera fomes", True),
    "Deodar": ("Cedrus deodara", True),
    "Utis": ("Alnus nepalensis", True),
    "BanjOak": ("Quercus incana", True),
}


def _safe_float(v: Any) -> float | None:
    if v in (None, "", "NA", "NaN", "nan", "null"):
        return None
    try:
        out = float(v)
        return out if out == out else None
    except (TypeError, ValueError):
        return None


def _safe_int(v: Any) -> int | None:
    f = _safe_float(v)
    return int(round(f)) if f is not None else None


def _lookup_treegoer_envelopes(species_names: set[str]) -> dict[str, dict[str, Any]]:
    """Stream TreeGOER text tables locally for a targeted set of botanical binomials."""
    tg_files = download_zenodo_bundle("treegoer")
    tax_path = tg_files["TreeGOER_Taxonomy.txt"]

    tg_candidates: dict[str, list[str]] = {}
    with tax_path.open("r", encoding="utf-8", errors="replace", newline="") as f:
        reader = csv.DictReader(f, delimiter="|")
        for row in reader:
            sp_key = row.get("Species", "").strip()
            sci_raw = row.get("scientificFinal", "").strip()
            sci_final = normalize_binomial(sci_raw)
            sp_norm = normalize_binomial(sp_key)
            for norm in (sp_norm, sci_final):
                if not norm:
                    continue
                bucket = tg_candidates.setdefault(norm, [])
                if sci_raw and sci_raw not in bucket:
                    bucket.insert(0, sci_raw)
                if sp_key and sp_key not in bucket:
                    bucket.append(sp_key)

    raw_to_cands: dict[str, list[str]] = {}
    unmatched: list[str] = []
    for sp in sorted(species_names):
        sp_norm = normalize_binomial(sp)
        if not sp_norm:
            continue
        if sp_norm in tg_candidates:
            raw_to_cands[sp_norm] = list(tg_candidates[sp_norm])
        else:
            unmatched.append(sp_norm)

    if unmatched:
        cache = GeoApiCache()
        gbif_res = gbif_species_match_batch(unmatched, cache)
        for sp_norm, info in gbif_res.items():
            cand = normalize_binomial(info.get("gbif_species") or info.get("gbif_canonical_name") or "")
            if cand in tg_candidates:
                raw_to_cands[sp_norm] = list(tg_candidates[cand])

    target_tg_keys = {k for cands in raw_to_cands.values() for k in cands}
    tg_data: dict[str, dict[str, Any]] = {k: {"treegoer_species": k} for k in target_tg_keys}

    # Read BIO01, BIO05, BIO06, BIO12 from TreeGOER_CHELSA.txt
    want_vars = {"bio01", "bio05", "bio06", "bio12"}
    with tg_files["TreeGOER_CHELSA.txt"].open("r", encoding="utf-8", errors="replace", newline="") as f:
        reader = csv.DictReader(f, delimiter="|")
        for row in reader:
            sp = row.get("species", "").strip()
            if sp not in target_tg_keys:
                continue
            var = (row.get("var", "") or "").strip().lower()
            if var not in want_vars:
                continue
            tg_data[sp][f"{var}_n"] = _safe_int(row.get("n"))
            tg_data[sp][f"{var}_q05"] = _safe_float(row.get("Q05"))
            tg_data[sp][f"{var}_q50"] = _safe_float(row.get("MEDIAN"))
            tg_data[sp][f"{var}_q95"] = _safe_float(row.get("Q95"))

    # Read Climatic Moisture Index from TreeGOER_CMI_2024.txt
    with tg_files["TreeGOER_CMI_2024.txt"].open("r", encoding="utf-8", errors="replace", newline="") as f:
        reader = csv.DictReader(f, delimiter="|")
        for row in reader:
            sp = row.get("species", "").strip()
            if sp not in target_tg_keys:
                continue
            tg_data[sp]["cmi_q05"] = _safe_float(row.get("Q05"))
            tg_data[sp]["cmi_q95"] = _safe_float(row.get("Q95"))

    resolved: dict[str, dict[str, Any]] = {}
    for sp_norm, cands in raw_to_cands.items():
        for tg_key in cands:
            rec = dict(tg_data.get(tg_key, {}))
            if rec.get("bio01_q05") is not None and rec.get("bio12_q05") is not None:
                resolved[sp_norm] = rec
                break
    return resolved


def reconcile_all() -> dict[str, Any]:
    """Update plants.json and indian_plantation_species_catalog.json with empirical TreeGOER bounds."""
    plants = json.loads(PLANTS_JSON_PATH.read_text(encoding="utf-8"))
    catalog = json.loads(INDIAN_CATALOG_PATH.read_text(encoding="utf-8"))

    all_binomials: set[str] = {normalize_binomial(r["scientific_name"]) for r in catalog}
    all_binomials |= {normalize_binomial(v[0]) for v in PLANTS_COMMON_TO_BINOMIAL.values()}
    envelopes = _lookup_treegoer_envelopes(all_binomials)

    # 1. Reconcile plants.json
    plants_matched = 0
    for item in plants:
        name = item["name"]
        sci, _ = PLANTS_COMMON_TO_BINOMIAL.get(name, ("", False))
        sci_norm = normalize_binomial(sci)
        env = envelopes.get(sci_norm)
        item["scientificName"] = sci
        if env is not None:
            t_min = env.get("bio06_q05") if env.get("bio06_q05") is not None else env["bio01_q05"]
            t_max = env.get("bio05_q95") if env.get("bio05_q95") is not None else env["bio01_q95"]
            # Guarantee physical ordering bio06_q05 <= bio01_q05 and bio05_q95 >= bio01_q95
            t_min = round(min(float(t_min), float(env["bio01_q05"])), 1)
            t_max = round(max(float(t_max), float(env["bio01_q95"]), t_min + 2.0), 1)
            r_min = round(float(env["bio12_q05"]), 0)
            r_max = round(max(float(env["bio12_q95"]), r_min + 50.0), 0)

            item["minTemperature"] = t_min
            item["maxTemperature"] = t_max
            item["minRainfall"] = r_min
            item["maxRainfall"] = r_max
            item["treegoerMatched"] = True
            item["envelopeProvenance"] = (
                f"TreeGOER (Kindt 2023) CHELSA v2.1 GBIF Q05-Q95 "
                f"(species='{env['treegoer_species']}', n={env.get('bio01_n')})"
            )
            item["treegoerEnvelope"] = {
                k: round(float(v), 3) if isinstance(v, float) else v
                for k, v in env.items()
                if k != "treegoer_species" and v is not None
            }
            plants_matched += 1
        else:
            item["treegoerMatched"] = False
            item["envelopeProvenance"] = "Application-only profile; source not independently verified; excluded from ESCA outcomes"
            item.pop("treegoerEnvelope", None)

    PLANTS_JSON_PATH.write_text(json.dumps(plants, indent=2) + "\n", encoding="utf-8")

    # 2. Reconcile indian_plantation_species_catalog.json
    cat_matched = 0
    for row in catalog:
        sci_norm = normalize_binomial(row.get("scientific_name", ""))
        env = envelopes.get(sci_norm)
        if env is not None:
            t_min = env.get("bio06_q05") if env.get("bio06_q05") is not None else env["bio01_q05"]
            t_max = env.get("bio05_q95") if env.get("bio05_q95") is not None else env["bio01_q95"]
            t_min = round(min(float(t_min), float(env["bio01_q05"])), 1)
            t_max = round(max(float(t_max), float(env["bio01_q95"]), t_min + 2.0), 1)
            r_min = round(float(env["bio12_q05"]), 0)
            r_max = round(max(float(env["bio12_q95"]), r_min + 50.0), 0)

            row["min_temperature"] = t_min
            row["max_temperature"] = t_max
            row["min_rainfall"] = r_min
            row["max_rainfall"] = r_max
            row["treegoer_matched"] = True
            row["envelope_provenance"] = (
                f"TreeGOER (Kindt 2023) CHELSA v2.1 GBIF Q05-Q95 "
                f"(species='{env['treegoer_species']}', n={env.get('bio01_n')})"
            )
            row["treegoer_envelope"] = {
                k: round(float(v), 3) if isinstance(v, float) else v
                for k, v in env.items()
                if k != "treegoer_species" and v is not None
            }
            cat_matched += 1
        else:
            row["treegoer_matched"] = False
            row["authoritative_source"] = None
            row["envelope_provenance"] = "Application-only profile; source not independently verified; excluded from ESCA outcomes"

    INDIAN_CATALOG_PATH.write_text(json.dumps(catalog, indent=2) + "\n", encoding="utf-8")
    _sync_catalog_csv(catalog)

    summary = {
        "plants_json_total": len(plants),
        "plants_json_treegoer_matched": plants_matched,
        "indian_catalog_total": len(catalog),
        "indian_catalog_treegoer_matched": cat_matched,
        "unmatched_plants_json": [p["name"] for p in plants if not p["treegoerMatched"]],
        "unmatched_indian_catalog": [r["scientific_name"] for r in catalog if not r["treegoer_matched"]],
    }
    ARTIFACTS_DIR.mkdir(parents=True, exist_ok=True)
    (ARTIFACTS_DIR / "treegoer_catalog_reconciliation.json").write_text(
        json.dumps(summary, indent=2) + "\n", encoding="utf-8"
    )
    return summary


if __name__ == "__main__":
    print(json.dumps(reconcile_all(), indent=2))
