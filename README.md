# ESCA-Restore: Reproducible Research Codebase

Official companion repository for:

> **ESCA-Restore: Evidential Multi-Source Screening, Hierarchical Spatio-Taxonomic Survival Modeling, and Conformal-LCB Portfolio Optimization for Forest Restoration**  
> Ashutosh Prasad, Priyan Mishra, and Jagadeesh Gopal  
> School of Computer Science Engineering and Information Systems, Vellore Institute of Technology, Vellore 632014, India

All experiments use strictly public, open-access empirical datasets and unauthenticated geospatial APIs (zero synthetic datasets, zero zero-stress imputation, zero hidden runtime mocks).

---

## Repository Structure

```text
Research-ESCA-Restore/
├── README.md                 # Setup, dataset instructions, verified metrics & reproduction guide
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

# 2. Verify SHA-256 locked runtime & ESCA unit/math/API tests (16 tests)
$env:PYTHONPATH = "."
python -m unittest ml.test_esca_pipeline ml.test_esca_math ml.test_esca_api -v

# 3. Start fail-closed Flask ML service (HTTP 503 if any SHA-256 digest mismatches)
python ml/app.py
```

---

## Reproducing Benchmarks from Public Raw Datasets

Processed intermediate parquets are excluded from Git to keep this repository lightweight. To rebuild Stages 0–4 from scratch:

1. **Auto-fetched public Zenodo & EO datasets** (downloaded into `ml/esca/raw/`):
   - **TreeGOER** (`10.5281/zenodo.13132613`), **ForestInnov** (`10.5281/zenodo.17045265`), **Western Ghats** (`10.5281/zenodo.10630501`), **Anamalai Traits** (`10.5281/zenodo.10643064`), and **Charles et al. 2018 Dryad/Zenodo** (`10.5061/dryad.t1rv6` / Zenodo `4963776`), plus Planetary Computer STAC (`esa-worldcover`, `jrc-gsw`, `cop-dem-glo-30`), ISRIC SoilGrids v2.0, NASA POWER, and CHELSA v2.1.
2. **Manual NERC EDS download required** (registration gate prevents scripted download):
   - **Banin et al. (2023)** (`https://doi.org/10.5285/935781e1-9119-4673-bd09-3fc76ae627d5`) — download the survival cohort archive from NERC EDS Environmental Information Data Centre and place under `ml/esca/raw/banin2023/` before running dataset enrichment.
3. **Run full benchmark + artifact regeneration:**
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
| **Stage 0** (Panel B, `n=9,890`) | Non-circular 10 m WorldCover + 30 m JRC (optical excluded) | DST `Macro-F1=0.7517`, `ECE=0.0254` (raw LGBM `0.0796`, Platt `0.0294`, isotonic `0.0385`, temp. `0.0793`); NC AUROC `0.6915` (LGBM `0.6015`) |
| **Stage 0** (Panel C1, `n=9,890`) | Strict mask-free 3-ch (no `soil_masked_flag` / Soil NaN masks) | DST `Macro-F1=0.7422`, `ECE=0.0408` (raw LGBM `0.0774`, Platt `0.0260`, isotonic `0.0293`); C/I `0.6778`, NC `0.6702` (LGBM `0.6116`) |
| **Stage 0** (Panel C2, `n=9,890`) | 2-ch OSM + Climate/DEM only (no SoilGrids) | DST `Macro-F1=0.7403`, `ECE=0.0266` (LGBM `0.1130`); NC AUROC `0.6708` (LGBM `0.5508`) |
| **Stage 2** (`N=3,377` Banin) | 5-Fold Spatial Block CV (`w_train∈[1,25]`, `w_eval∈[1,200]`) | GPBoost Beta-Binomial `wBrier=0.07424` (clipped LGBM controls `0.07628` / `0.07567`; Null Mean `0.08252`, `p=0.1515`); Study `0.06816`; LOCO `0.07476`; Random bias `+0.04383`; A3 `0.07368`; fine semivariogram `[0,10) km γ=0.01604` vs. sill `0.05107` |
| **Stage 3** (`N=3,377`, leak-isolated) | Cross-block nested conformal (`1−α=0.90` & `α∈[0.10,0.30]`) | Raw `78.03%` → ESCA **`91.00%`** (Winkler `1.0127`; Split `90.64%`, `1.0055`); `α=0.30`: `71.57%` cov., `97.54%` defer / `2.46%` rec. / `0.00%` excl. |
| **Stage 4** (clean `N=51` sites) | Hygiene-audited NSGA-II (`w_max=0.45`, zero stress imputation) | Rao `0.4921` (`p=5.15e-10` vs Top-1), Pt.SF `0.1057` vs `0.1653` (`p=0.0179`), Stress `1.7957` vs Equal-Wt `2.4215` (`p=9.15e-08`; Equal-Wt Pt.SF `0.0943`, `p=0.0153`); **vs Point NSGA-II: non-significant (`p=0.371–1.000`)** |
| **Auxiliary** (within-cohort) | Equal-parity individual-tree benchmarks | ForestInnov (`n=21,608`): `+Species OHE` LogReg `AUC=0.8556`/`ECE=0.0366` beats GPBoost `0.8083`/`0.0437`; Western Ghats (`n=4,288` of `5,379`): `Brier=0.18481`, `ECE=0.0287`; Wet Tropics AU (`n=6,657`): `AUROC=0.6613`, `ECE=0.0435` |

---

## Citation & License
Released under the MIT License (`LICENSE`). Code and artifacts are provided strictly for reproducible scientific evaluation.
