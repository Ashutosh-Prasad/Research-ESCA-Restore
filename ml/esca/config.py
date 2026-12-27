"""Central configuration, verified endpoints, and reproducible paths for ESCA-Restore."""

from __future__ import annotations

import hashlib
import json
import math
from pathlib import Path
from typing import Any

ML_DIR: Path = Path(__file__).resolve().parent.parent
PROJECT_ROOT: Path = ML_DIR.parent
CACHE_DIR: Path = ML_DIR / ".cache" / "esca"
REMOTE_CACHE_DIR: Path = CACHE_DIR / "remote"
SQLITE_CACHE_PATH: Path = CACHE_DIR / "geo_api_cache.sqlite"
PROCESSED_DIR: Path = ML_DIR / "esca" / "processed"
ARTIFACTS_DIR: Path = ML_DIR / "artifacts" / "esca"
TABLES_DIR: Path = ARTIFACTS_DIR / "tables"
FIGURES_DIR: Path = ARTIFACTS_DIR / "figures"
MANUSCRIPT_DIR: Path = PROJECT_ROOT / "Research" / "manuscript"

RANDOM_SEEDS: tuple[int, ...] = (42, 101, 202, 303, 404)
PRIMARY_SEED: int = 42

# Live public HTTP API endpoints (verified open-access on Windows, no auth key required)
SOILGRIDS_URL: str = "https://rest.isric.org/soilgrids/v2.0/properties/query"
CHELSA_BIO_BASE_URL: str = "https://os.zhdk.cloud.switch.ch/chelsav2/GLOBAL/climatologies/1981-2010/bio"
ERA5_ARCHIVE_URL: str = "https://archive-api.open-meteo.com/v1/archive"
OPEN_METEO_ELEVATION_URL: str = "https://api.open-meteo.com/v1/elevation"
OPENTOPODATA_SRTM_URL: str = "https://api.opentopodata.org/v1/srtm30m"
NASA_POWER_CLIMATOLOGY_URL: str = "https://power.larc.nasa.gov/api/temporal/climatology/point"
NASA_POWER_MONTHLY_URL: str = "https://power.larc.nasa.gov/api/temporal/monthly/point"
PC_STAC_URL: str = "https://planetarycomputer.microsoft.com/api/stac/v1"
GBIF_MATCH_URL: str = "https://api.gbif.org/v1/species/match"

# Verified public dataset records
ZENODO_RECORDS: dict[str, dict[str, Any]] = {
    "treegoer": {
        "record_id": "13132613",
        "doi": "10.5281/zenodo.13132613",
        "files": [
            "TreeGOER_Taxonomy.txt",
            "TreeGOER_CMI_2024.txt",
            "TreeGOER_Tmo10_2024.txt",
            "TreeGOER_CHELSA.txt",
        ],
    },
    "acacia_koa": {
        "record_id": "25217466",
        "doi": "10.5281/zenodo.25217466",
        "files": [
            "AK_SURV.csv",
            "AK_PLT_GEO.csv",
        ],
    },
}

DRYAD_RECORDS: dict[str, dict[str, Any]] = {
    "charles_2018": {
        "doi": "10.5061/dryad.t1rv6",
        "version_number": 1,
        "sha256": {
            "Charles_et_al_data_JAPPL-2017-00852.csv": "879bdde78b2f9d76e8bb08b0f612e971c91a5f68bf9623e64fdc8817fa93ab67",
            "Charles_et_al_trait_data_JAPPL-2017-00852.csv": "9265f7942f8618a3e68aa056ab1c3292caae55cddfb76c23bffa12b32ea42ec5",
        },
        "files": [
            "Charles_et_al_data_JAPPL-2017-00852.csv",
            "Charles_et_al_trait_data_JAPPL-2017-00852.csv",
        ],
    },
}

# Local raw public archives (SHA-256 governed under ml/external_real_data)
LOCAL_DATASETS: dict[str, Path] = {
    "banin_survival": ML_DIR / "external_real_data" / "raw" / "se_asia_banin" / "extracted" / "data" / "df_survival_nov2022.csv",
    "banin_height": ML_DIR / "external_real_data" / "raw" / "se_asia_banin" / "extracted" / "data" / "df_height_nov2022.csv",
    "banin_studies": ML_DIR / "external_real_data" / "raw" / "se_asia_banin" / "extracted" / "data" / "df_study_details.csv",
    "forestinnov": ML_DIR / "external_real_data" / "africa" / "cote_divoire" / "Data_ForestInnov.csv",
    "western_ghats_survival": ML_DIR / "external_real_data" / "india" / "western_ghats" / "01_survivalData.csv",
    "western_ghats_names": ML_DIR / "external_real_data" / "india" / "western_ghats" / "02_nameMatch.csv",
    "western_ghats_plots": ML_DIR / "external_real_data" / "india" / "western_ghats" / "04_table1.csv",
    "anamalai_traits": ML_DIR / "external_real_data" / "india" / "anamalai_trait_data_2024.csv",
    "eastern_himalaya_km": ML_DIR / "external_real_data" / "india" / "eastern_himalaya_extracted" / "Borawake_etal_EcologicalRestoration_Data" / "KM_test.csv",
    "sebangau_summary": ML_DIR / "external_real_data" / "raw" / "sebangau_indonesia" / "extracted" / "data" / "outplanting_cohort_summary.csv",
    "plantability_osm": ML_DIR / "plantability_dataset.csv",
    "indian_catalog": PROJECT_ROOT / "data" / "indian_plantation_species_catalog.json",
}


def ensure_directories() -> None:
    """Create cache, processed data, artifact, and manuscript output directories."""
    for directory in (
        CACHE_DIR,
        REMOTE_CACHE_DIR,
        PROCESSED_DIR,
        ARTIFACTS_DIR,
        TABLES_DIR,
        FIGURES_DIR,
        MANUSCRIPT_DIR,
    ):
        directory.mkdir(parents=True, exist_ok=True)


def compute_sha256(path: Path) -> str:
    """Return hex SHA-256 digest for an on-disk file."""
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def json_sanitize(obj: Any) -> Any:
    """Recursively replace NaN/Inf floats with None and coerce NumPy scalars for strict JSON."""
    if isinstance(obj, dict):
        return {str(k): json_sanitize(v) for k, v in obj.items()}
    if isinstance(obj, (list, tuple)):
        return [json_sanitize(v) for v in obj]
    if hasattr(obj, "item"):
        obj = obj.item()
    if isinstance(obj, float):
        if math.isnan(obj) or math.isinf(obj):
            return None
        return obj
    if isinstance(obj, Path):
        return str(obj)
    return obj


def write_json(path: Path, payload: Any) -> None:
    """Write strict RFC-8259 JSON without NaN/Infinity tokens using LF line endings."""
    path.parent.mkdir(parents=True, exist_ok=True)
    sanitized = json_sanitize(payload)
    with path.open("w", encoding="utf-8", newline="\n") as fh:
        fh.write(json.dumps(sanitized, indent=2, allow_nan=False))
