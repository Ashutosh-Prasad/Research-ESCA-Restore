<div align="center">

# ESCA-Restore: Evidential Screening, Spatial Survival Prediction, and Uncertainty-Aware Portfolio Optimization

### End-to-end geospatial screening, hierarchical mixed-effects survival modeling, conformal uncertainty quantification, and multi-species portfolio optimization for forest restoration

[![Python 3.13](https://img.shields.io/badge/Python-3.13-3776AB?logo=python&logoColor=white)](https://www.python.org/)
[![GPBoost](https://img.shields.io/badge/Survival-Beta--Binomial%20GPBoost-02569B)](https://github.com/fabsig/GPBoost)
[![PyTorch](https://img.shields.io/badge/Stage%200-Evidential%20DST-EE4C2C?logo=pytorch&logoColor=white)](https://pytorch.org/)
[![License: MIT](https://img.shields.io/badge/License-MIT-2ea44f.svg)](LICENSE)
[![Reproducible](https://img.shields.io/badge/Research-Reproducible-7C3AED)](#reproduce-the-study)

**Research code, SHA-256 verified runtime artifacts, frozen experiment metrics, publication figures, and operational stack for ESCA-Restore.**

</div>

![ESCA-Restore End-to-End Architecture](figures/fig1_esca_architecture.png)

## Why this repository exists

Forest-restoration planning tools routinely rely on uncalibrated weighted overlays and evaluate models under naive random splits that leak spatial autocorrelation across nearby trial sites. **ESCA-Restore** decouples physical surface availability from biological suitability and quantifies transfer risk across five stages:

1. **Stage 0 — Evidential Multi-Source Screening:** Fuses OpenStreetMap, SoilGrids v2.0, Copernicus DEM/climate, and Earth-observation (ESA WorldCover / JRC Global Surface Water) evidence via an Evidential Neural Dempster–Shafer network exposing cross-source conflict and vacuity.
2. **Stage 1 — Species-Niche Alignment:** Reconciles `752/907` woody taxa against TreeGOER CHELSA v2.1 environmental envelopes (`Q05–Q95`), standardized median-IQR niche margins, FAO-56 water balance, and terrain indices.
3. **Stage 2 — Hierarchical Survival Prediction:** Estimates 24-month cohort survival using a Two-Step Empirical Profile Beta-Binomial GPBoost model with crossed study and species random effects under matched trial weighting (`w_train ∈ [1, 25]`, `w_eval ∈ [1, 200]`).
4. **Stage 3 — Replicate-Masked AOA & Spatial Conformal Gate:** Applies TreeSHAP-weighted Area of Applicability diagnostics with site-replicate masking and internally cross-fitted spatial conformal calibration (`1 − α = 0.90`).
5. **Stage 4 — Conformal-LCB NSGA-II Portfolio Optimization:** Balances conformal lower-bound survival, Rao quadratic functional diversity, and empirical climate-margin stress across multi-species restoration sites, integrated into a SHA-256 verified **Flask + Spring Boot + React** decision-support stack.

## Results at a glance

| Stage / Benchmark | Key Finding (Verified Test Output) |
|---|---|
| **Stage 0** Non-Circular Verification (`n = 9,890`) | 3-ch Evidential DST: **0.7517** Macro-F1, **0.8317** ROC-AUC, **0.1529** Brier, **0.0254** ECE (vs. `0.0796` LightGBM) |
| **Stage 0** OSM–EO Conflict Localization (`n = 2,668 / 9,890`) | 3-ch Non-Commitment AUROC: **0.6915** (4-ch Conflict/Ignorance: **0.7555**) |
| **Stage 2** Banin et al. Cohorts (`N = 3,377`, `112` sites) | Spatial-Block wBrier **0.07424** (5-seed `0.07442 ± 0.00015`), Study-Group **0.06816**, LOCO **0.07477**; Naive Random CV **0.03041** (`+0.04383` optimism bias) |
| **Stage 2** External Tree Cohorts (`n = 32,553` trees) | Equal-parity plot/species CV across Western Ghats (`0.0287` ECE), Wet Tropics QLD (`0.6613` AUROC, `0.0435` ECE), and ForestInnov (`0.0441` species-RE ECE) |
| **Stage 3** Spatial Conformal UQ (`1 − α = 0.90`) | Pooled 5-fold coverage restored from `78.03%` (raw GPBoost) to **91.00%** (`89.89%` in-AOA, `95.34%` out-AOA; `100.00%` single-species deferral at `α = 0.10`) |
| **Stage 4** Multi-Species Portfolios (`N = 56` sites) | Conformal-LCB NSGA-II: **1.4685** stress (`−9.3%` vs. point NSGA-II, `p = 0.0121`), **0.1063** point shortfall vs. `0.1716` Top-1 (`p = 0.0037`), **0.4787** Rao diversity (`p = 7.55e-11`); mean realized survival differences (`0.6015`) are non-significant (`p = 0.611 / 0.948`) |

See [`experiments/metrics/`](experiments/metrics/) and [`experiments/tables/`](experiments/tables/) for complete saved experimental outputs.

## Repository structure

```text
Research-ESCA-Restore/
├── data/                         # Verified species catalogs (Indian plantation & botanical metadata)
├── experiments/
│   ├── metrics/                  # Frozen JSON benchmark outputs across Stages 0–4 & external cohorts
│   └── tables/                   # Publication LaTeX tables
├── figures/                      # Publication figures (Fig. 1–4, PNG + vector SVG)
├── ml/
│   ├── esca/                     # Core Stages 0–4 pipeline, remote archive fetcher, EO clients & inference
│   ├── artifacts/esca/           # SHA-256 verified runtime models + cached evaluation bundles
│   ├── app.py                    # Flask inference microservice (/esca/screen, /predict-survival, /optimize-portfolio)
│   ├── plantability_dataset.csv  # Stage 0 Indian OSM-EO centroid screening dataset (N = 9,935)
│   └── test_esca_*.py            # Mathematical invariant, zero-leakage & REST API unit tests
├── src/                          # Section 7 Spring Boot backend & JUnit integration suite
├── frontend/                     # Section 7 React decision UI source & tests
├── pom.xml                       # Maven build configuration
├── requirements.lock             # Exact pinned Python 3.13 environment
└── README.md
```

## Public data sources & provenance

All empirical observations derive from publicly archived ecological datasets and open-access Earth-observation services (not redistributed inside this repository where governed by upstream archives; fetched via `ml/esca/fetch_remote_datasets.py`):

- **Banin et al. (2023)** Asian restoration survival cohorts — NERC EDS (`doi:10.5285/935781e1-9119-4673-bd09-3fc76ae627d5`)
- **TreeGOER (2024)** Global woody species environmental envelopes — Zenodo (`doi:10.5281/zenodo.13132613`)
- **Osuri et al. (2024)** Anamalai Hills functional traits — Zenodo (`doi:10.5281/zenodo.10643064`)
- **ForestInnov / Konate et al. (2025)** Cote d'Ivoire survival trials — Zenodo (`doi:10.5281/zenodo.17045265`)
- **Raman et al. (2024)** Western Ghats mixed-native restoration — Zenodo (`doi:10.5281/zenodo.10630501`)
- **Charles et al. (2018)** Wet Tropics Queensland seedling survival — Dryad / Zenodo (`doi:10.5061/dryad.t1rv6`)
- **Geospatial APIs:** Microsoft Planetary Computer STAC (ESA WorldCover 10 m, Copernicus GLO-30 DEM, JRC Global Surface Water), SoilGrids v2.0, NASA POWER, and CHELSA v2.1.

## Reproduce the study

### 1. Set up Python environment

```powershell
python -m venv .venv
.\.venv\Scripts\Activate.ps1
python -m pip install --upgrade pip
python -m pip install -r requirements.lock
```

### 2. Run ESCA-Restore invariant & API tests

```powershell
python -m unittest ml/test_esca_math.py ml/test_esca_pipeline.py ml/test_esca_api.py -v
```

### 3. Download remote archives & re-run full Stages 0–4 benchmark suite

```powershell
python -m ml.esca.fetch_remote_datasets
python -m ml.esca.reconcile_catalogs_treegoer
python -m ml.esca.build_enriched_datasets
python -m ml.esca.run_all_experiments
```

### 4. Start the operational Flask runtime (optional)

```powershell
python ml/app.py
```

### 5. Build / verify operational Spring Boot & React components (optional)

```powershell
mvn "-Dspring.profiles.active=test" test
npm --prefix frontend install
npm --prefix frontend test -- --watchAll=false --runInBand
```

## Citation & competing-interest disclosure note

If you build upon this codebase, please cite the accompanying manuscript (`ESCA-Restore: Evidential Screening, Spatial Survival Prediction, and Uncertainty-Aware Portfolio Optimization for Forest Restoration`, A. Prasad, P. Mishra, J. Gopal, Vellore Institute of Technology).

*Related Intellectual Property Note:* Co-inventors P. Mishra, A. Prasad, and J. Gopal are named on published Indian Patent Application No. **IN202641067692 A1** (Applicant: Vellore Institute of Technology, published 5 June 2026) concerning geospatial land segmentation and cluster-adaptive suitability scoring. The statistical survival, evidential DST fusion, conformal calibration, and Conformal-LCB portfolio methods implemented in `ml/esca/` represent distinct research contributions evaluated on public ecological archives.
