# ESCA-Restore: Reproducible Research Codebase

Official companion repository (release `v1.0.0-esca-restore`) for:

> **ESCA-Restore: Evidential Multi-Source Screening, Hierarchical Spatio-Taxonomic Survival Modeling, and Conformal-LCB Portfolio Optimization for Forest Restoration**  
> Ashutosh Prasad, Priyan Mishra, and Jagadeesh Gopal  
> School of Computer Science Engineering and Information Systems, Vellore Institute of Technology, Vellore 632014, India

All experiments use strictly public, open-access empirical datasets and unauthenticated geospatial APIs (zero synthetic datasets, zero zero-stress imputation in Stage 4, zero hidden runtime mocks).

---

## Repository Structure

```text
Research-ESCA-Restore/
├── README.md                 # Setup, exact dataset paths, verified metrics & reproduction guide
├── LICENSE                   # MIT License
├── requirements.lock         # Exact pinned Python 3.13 environment (incl. pymoo==0.6.2)
├── pom.xml                   # Spring Boot 3.3.5 backend build descriptor
├── run-backend.ps1           # Windows backend launcher
├── data/                     # Indian plantation catalog reconciled with TreeGOER Q05–Q95 bounds
├── experiments/
│   ├── metrics/              # Stage 0–4 verified JSON outputs & audit summaries
│   └── tables/               # Generated LaTeX booktabs tables (Tables 1–5)
├── figures/                  # Publication figures (SVG + 300-DPI PNG, Figs. 0–4)
├── ml/
│   ├── app.py                # Fail-closed Flask ML microservice (5x SHA-256 verified)
│   ├── requirements.txt      # Pinned Python dependencies
│   ├── plantability_dataset.csv
│   ├── artifacts/esca/       # Verified JSONs, tables, figures & 5 SHA-256 locked runtime artifacts
│   ├── esca/                 # Stage 0–4 pipeline source modules
│   └── test_esca_*.py        # Unit, math-invariant, and Flask API integrity tests
├── src/                      # Spring Boot backend (fail-closed EO clients, env-backed JWT & ESCA)
└── frontend/                 # React 18 UI separating conformal bounds from rule-only fallbacks
```

---

## Quick Start (Windows PowerShell)

```powershell
# 1. Install exact pinned environment (Python 3.13)
python -m pip install -r requirements.lock

# 2. Verify SHA-256 locked runtime & ESCA unit/math/API tests (17 tests)
$env:PYTHONPATH = "."
python -m unittest ml.test_esca_pipeline ml.test_esca_math ml.test_esca_api -v

# 3. Start fail-closed Flask ML service (HTTP 503 if any SHA-256 digest mismatches)
python ml/app.py
```

---

## Reproducing Benchmarks from Public Raw Datasets

Processed intermediate parquets and third-party raw archives are excluded from Git to keep this repository lightweight and respect source licenses. Place downloaded raw datasets at the **exact paths configured in `ml/esca/config.py`**:

| Dataset Key | Source / DOI | Exact Path Expected by `ml/esca/config.py` |
|---|---|---|
| **Banin et al. (2023)** *(manual NERC EDS login)* | https://doi.org/10.5285/935781e1-9119-4673-bd09-3fc76ae627d5 | `ml/external_real_data/raw/se_asia_banin/extracted/data/df_survival_nov2022.csv`<br>`ml/external_real_data/raw/se_asia_banin/extracted/data/df_height_nov2022.csv`<br>`ml/external_real_data/raw/se_asia_banin/extracted/data/df_study_details.csv` |
| **ForestInnov (2025)** | `10.5281/zenodo.17045265` | `ml/external_real_data/africa/cote_divoire/Data_ForestInnov.csv` |
| **Western Ghats (2024)** | `10.5281/zenodo.10630501` | `ml/external_real_data/india/western_ghats/01_survivalData.csv`<br>`ml/external_real_data/india/western_ghats/02_nameMatch.csv`<br>`ml/external_real_data/india/western_ghats/04_table1.csv` |
| **Anamalai Traits (2024)** | `10.5281/zenodo.10643064` | `ml/external_real_data/india/anamalai_trait_data_2024.csv` |
| **Eastern Himalaya** | Borawake et al. archive | `ml/external_real_data/india/eastern_himalaya_extracted/Borawake_etal_EcologicalRestoration_Data/KM_test.csv`<br>`ml/external_real_data/india/eastern_himalaya_extracted/Borawake_etal_EcologicalRestoration_Data/RGR.csv` |
| **Sebangau Summary** | Public cohort archive | `ml/external_real_data/raw/sebangau_indonesia/extracted/data/outplanting_cohort_summary.csv` |
| **Plantability & Catalog** | Included in this repo | `ml/plantability_dataset.csv` and `data/indian_plantation_species_catalog.json` |
| **Auto-fetched Zenodo** | `TreeGOER` (`10.5281/zenodo.13132613`), `Charles et al.` (`10.5281/zenodo.4963776`), `Acacia koa` (`10.5281/zenodo.25217466`) | Automatically cached into `ml/.cache/esca/remote/` by `fetch_remote_datasets.py` |

External EO APIs (unauthenticated): Planetary Computer STAC (`esa-worldcover`, `jrc-gsw`, `cop-dem-glo-30`), ISRIC SoilGrids v2.0, NASA POWER, and CHELSA v2.1.

Run full ingestion, benchmarks, and SHA-256 runtime artifact generation:
```powershell
$env:PYTHONPATH = "."
python -m ml.esca.fetch_remote_datasets
python -m ml.esca.build_enriched_datasets
python -m ml.esca.run_all_experiments
python -m ml.esca.train_production_artifacts
```

---

## Verified Headline Metrics (`experiments/metrics/`)

| Stage | Evaluation | Key Verified Metric |
|---|---|---|
| **Stage 0** (Panel B, `n=9,890`) | Non-circular 10 m WorldCover + 30 m JRC proxy target (optical excluded) | DST `Macro-F1=0.7517`, `ECE=0.0254` (raw LGBM `0.0796`, Platt `0.0294`, isotonic `0.0385`, temp. `0.0793`); NC AUROC `0.6915` (LGBM `0.6015`) |
| **Stage 0** (Panel C1, `n=9,890`) | Strict mask-free 3-ch (no `soil_masked_flag` / Soil NaN masks) | DST `Macro-F1=0.7422`, `ECE=0.0408` (raw LGBM `0.0774`, Platt `0.0260`, isotonic `0.0293`); C/I `0.6778`, NC `0.6702` (LGBM `0.6116`) |
| **Stage 0** (Panel C2, `n=9,890`) | 2-ch OSM + Climate/DEM only (no SoilGrids) | DST `Macro-F1=0.7403`, `ECE=0.0266` (LGBM `0.1130`); NC AUROC `0.6708` (LGBM `0.5508`) |
| **Stage 2** (`N=3,377` Banin) | 5-Fold Spatial Block CV (`w_train∈[1,25]`, `w_eval∈[1,200]`) | GPBoost Beta-Binomial `wBrier=0.07424` (clipped LGBM controls `0.07628` / `0.07567`; Null Mean `0.08252`, `p=0.1515`, Holm `1.0000`); Study `0.06816`; LOCO `0.07476`; Random bias `+0.04383`; A3 `0.07368`; fine semivariogram `[0,10) km γ=0.01604` vs. sill `0.05107` |
| **Stage 3** (`N=3,377`, leak-isolated) | Exact `ceil((n+1)(1−α))` cross-block conformal (`1−α=0.90`, empirical pooled cov.) | Raw `78.03%` → ESCA **`90.97%`** (Winkler `1.0127`; Split `90.61%`, `1.0055`); `α=0.30`: `71.57%` cov., `97.54%` defer / `2.46%` rec. / `0.00%` excl. |
| **Stage 4** (clean `N=51` sites) | Hygiene-audited NSGA-II (`w_max=0.45`, no zero-stress imputation) | Rao `0.4928` (`p=5.15e-10`, Holm-12 `6.17e-09` vs Top-1), Pt.SF `0.1059` vs `0.1653` (`p=0.0163`, Holm-12 `0.1630`), Stress `1.7948` vs Equal-Wt `2.4215` (`p=3.09e-07`; Equal-Wt Pt.SF `0.0943`, `p=0.0174`); **vs Point NSGA-II: non-significant (`p=0.586–0.992`, Holm-12=1.000)** |
| **Auxiliary** (within-cohort) | Equal-parity individual-tree benchmarks | ForestInnov (`n=21,608`): `+Species OHE` LogReg `AUC=0.8556`/`ECE=0.0366` beats GPBoost `0.8079`/`0.0438`; Western Ghats (`n=4,288` of `5,379`): `Brier=0.18481`, `ECE=0.0287`; Wet Tropics AU (`n=6,657`, `25` CSV codes; source abstract states `24`): `AUROC=0.6614`, `ECE=0.0443` |

---

## Citation & License
Released under the MIT License (`LICENSE`). Tag `v1.0.0-esca-restore` pins the exact submission release. Code and artifacts are provided strictly for reproducible scientific evaluation.
