# ESCA-Restore: Reproducible Research Codebase

Official companion repository for:

> **ESCA-Restore: Evidential Multi-Source Screening, Hierarchical Spatio-Taxonomic Survival Modeling, and Conformal-LCB Portfolio Optimization for Forest Restoration**
> Ashutosh Prasad, Priyan Mishra, and Jagadeesh Gopal
> School of Computer Science Engineering and Information Systems, Vellore Institute of Technology, Vellore 632014, India

The ESCA benchmarks use public, open-access empirical outcome data and unauthenticated geospatial APIs; they do not use synthetic outcome data or hidden runtime mocks. Stage 4 excludes missing TreeGOER stress values; Rao-distance traits use within-site median imputation, with zero used only when an entire trait is missing at that site. Runtime artifacts under `ml/artifacts/esca/runtime/` are locked as `binary` via `.gitattributes` so their SHA-256 digests match identically across Windows, Linux, macOS, and GitHub archives.


> **Research scope:** Manuscript metrics and tables are produced by `ml.esca.run_all_experiments` from the documented empirical inputs. The optional Java, Flask, and React application is a separate integration harness; its operational scoring and fallback paths do not produce paper results. Live scoring remains fail-closed unless the validation gates are enabled, unknown taxa are deferred for field audit, and Stage 4 is an offline retrospective benchmark.

> **Manuscript snapshot:** Use the [`esca-restore` tag](https://github.com/Ashutosh-Prasad/Research-ESCA-Restore/tree/esca-restore) for the exact archived code/results snapshot cited by the paper. The current `main` branch is a different snapshot: Stage 2 wBrier is `0.07367` on `main` vs. `0.07424` in the tagged paper snapshot; Stage 3 ESCA coverage is `90.88%` vs. `90.97%`; Stage 4 mean Rao diversity is `0.4919` vs. `0.4928`. These differences have not been reconciled. Use the tag, not `main`, to check the manuscript's reported results.

---

## Quick Start (Windows / Linux / macOS)

```bash
# 1. Install exact pinned environment (Python 3.13)
python -m pip install -r requirements.lock

# Verify tracked processed-input checksums
python -m ml.esca.verify_processed_inputs

# 2. Verify processed-input hashes, then run ESCA unit/math/API, downloader, and plant-catalog consistency tests (28 tests)
PYTHONPATH=. python -m ml.esca.verify_processed_inputs
PYTHONPATH=. python -m unittest ml.test_esca_pipeline ml.test_esca_math ml.test_esca_api ml.test_dryad_bundle_download ml.test_zenodo_bundle_download ml.test_plant_catalog_reconciliation ml.test_source_manifest -v

# 3. Start fail-closed Flask ML service (HTTP 503 if any SHA-256 digest mismatches)
python ml/app.py
```
*(Windows PowerShell: use `$env:PYTHONPATH = "."` before step 2.)*

---

## Reproducing Benchmarks from Public Raw Datasets

The tracked processed Parquet inputs and OOF predictions support the experiment rerun without third-party raw downloads. Run `python -m ml.esca.verify_processed_inputs` first to check the SHA-256 manifest for all tracked processed Parquets. Raw archives are not bundled. The source records below identify the source, reuse terms, and role of each dataset. The East Himalaya and Sebangau data are used only for species-name reconciliation; they do not contribute outcome rows to the paper benchmarks.

Machine-readable source identifiers, reuse terms, roles, and Charles et al. raw-file digests are recorded in [`ml/esca/source_manifest.json`](ml/esca/source_manifest.json). The Indian plant-profile catalog is application metadata, not an empirical outcome dataset. Its 145 TreeGOER-matched climate envelopes are source-derived; the remaining 20 profiles and all non-envelope attributes are unverified application metadata. Only the 145 TreeGOER-matched catalog names enter the taxonomy-union count; the 20 unmatched names are excluded. No catalog profile contributes an ESCA outcome, training row, or benchmark result. Its JSON and CSV exports are checked for identical climate ranges; the catalog scope is recorded in [`ml/canonical_input_manifest.json`](ml/canonical_input_manifest.json). The complete Python environment is recorded in `requirements.lock`; `requirements.in` lists the project's direct dependencies.

| Dataset | Public source and license | Pipeline role / raw files |
|---|---|---|
| Banin et al. (2023) | [NERC EIDC DOI](https://doi.org/10.5285/935781e1-9119-4673-bd09-3fc76ae627d5), OGL-UK-3.0 | Primary aggregated survival and height cohorts: `df_survival_nov2022.csv`, `df_height_nov2022.csv`, and `df_study_details.csv`. Public EIDC data ZIP is available without account login. |
| ForestInnov (2025) | [Zenodo DOI](https://doi.org/10.5281/zenodo.17045265), CC BY 4.0 | Auxiliary tree-level survival cohort: `Data_ForestInnov.csv`. |
| Western Ghats (2024) | [Zenodo DOI](https://doi.org/10.5281/zenodo.10630501), CC BY 4.0 | Auxiliary survival cohort and name/plot metadata. |
| Anamalai traits (2024) | [Zenodo DOI](https://doi.org/10.5281/zenodo.10643064), CC BY 4.0 | Species trait covariates; not an outcome cohort. |
| Eastern Himalaya (Borawake et al., 2022) | [Dryad DOI](https://doi.org/10.5061/dryad.qrfj6q5hr), CC0 | `KM_test.csv` species names only for taxonomy-union reconciliation. Its outcome rows, `GR.csv`, and `RGR.csv` are not used in the paper benchmarks. |
| Sebangau cohort summary | [NERC EIDC DOI](https://doi.org/10.5285/23e48f2b-cdd9-49bf-8048-f17771d72d9b), OGL-UK-3.0 | Species names only for taxonomy-union reconciliation. |
| TreeGOER | [Zenodo DOI](https://doi.org/10.5281/zenodo.13132613), CC BY 4.0 | Taxonomy and climate-envelope source files downloaded by the pipeline. |
| Charles et al. (2018) | [Dryad DOI](https://doi.org/10.5061/dryad.t1rv6), CC0 | Auxiliary outcome and trait CSVs. Dryad's official file-download API requires a user API token. Set `DRYAD_API_TOKEN` in the environment before raw-data collection; never put the token in a file. The public record and checksums can be inspected without the token. |
| Acacia koa | [Zenodo DOI](https://doi.org/10.5281/zenodo.25217466), CC BY 4.0 | Auxiliary survival and plot metadata. |
| Stage 0 plantability proxy | OpenStreetMap-derived points, ODbL 1.0; retrieved 2026-04-10 UTC (recorded in `fetched_at_utc`), tracked checksum in `ml/esca/source_manifest.json` | Weak-label vector screening input. Panel B evaluates against a separate proxy reference derived from ESA WorldCover and JRC Global Surface Water; neither reference is field-verified plantability. |

Required source attributions: `Contains data supplied by UK Centre for Ecology & Hydrology.`; `OpenStreetMap contributors; data available under ODbL 1.0 at https://www.openstreetmap.org/copyright.` ESA WorldCover and JRC citation/credit requirements are recorded in `ml/esca/source_manifest.json`.

To rebuild the enriched datasets from raw sources, first download the cited public datasets into the paths declared in `ml/esca/config.py`. Then run:

```powershell
$env:PYTHONPATH = "."
python -m ml.esca.fetch_remote_datasets
python -m ml.esca.build_enriched_datasets
python -m ml.esca.run_all_experiments
python -m ml.esca.train_production_artifacts
```

A raw-source rebuild involving Charles et al. requires an official Dryad API token. Without it, the verified scope is the offline experiment rerun from the tracked processed inputs; it does not establish raw-to-processed lineage for the Charles CSVs.

A full experiment run writes canonical metrics, tables, and figures under `ml/artifacts/esca/`; manuscript-format table and figure copies are stored under `Research/manuscript/`.

External EO APIs (unauthenticated): Planetary Computer STAC (`esa-worldcover`, `jrc-gsw`, `cop-dem-glo-30`), ISRIC SoilGrids v2.0, NASA POWER, and CHELSA v2.1. These live sources can change; tracked processed Parquets are the canonical experiment inputs and are checked by SHA-256.


---

## Verified Headline Metrics (`ml/artifacts/esca/`)

| Stage | Evaluation | Key Verified Metric |
|---|---|---|
| **Stage 0** (Panel B, `n=9,890`) | Non-circular 10 m WorldCover + 30 m JRC proxy target (optical excluded) | DST `Macro-F1=0.7517`, `ECE=0.0254` (raw LGBM `0.0796`, Platt `0.0294`, isotonic `0.0385`, temp. `0.0793`); NC AUROC `0.6915` (LGBM `0.6015`) |
| **Stage 0** (Panel C1, `n=9,890`) | Strict mask-free 3-ch (no `soil_masked_flag` / Soil NaN masks) | DST `Macro-F1=0.7422`, `ECE=0.0408` (raw LGBM `0.0774`, Platt `0.0260`, isotonic `0.0293`); C/I `0.6778`, NC `0.6702` (LGBM `0.6116`) |
| **Stage 0** (Panel C2, `n=9,890`) | 2-ch OSM + Climate/DEM only (no SoilGrids) | DST `Macro-F1=0.7403`, `ECE=0.0266` (LGBM `0.1130`); NC AUROC `0.6708` (LGBM `0.5508`) |
| **Stage 2** (`N=3,377` Banin) | 5-Fold Spatial Block CV (`w_train in [1,25]`, `w_eval in [1,200]`) | GPBoost Beta-Binomial `wBrier=0.07367` (clipped LGBM `0.07628` / `0.07567`; Null Mean `0.08252`, paired `p=0.1319`, Holm `1.0000`); Study `0.06797`; LOCO `0.07479`; Random bias `+0.04327` (`0.03040` vs `0.07367`); A3 `0.07361`; fine semivariogram `[0,10) km gamma=0.01604` vs. sill `0.05107` |
| **Stage 3** (`N=3,377`, leak-isolated) | Exact `ceil((n+1)(1-alpha))` cross-block conformal (`1-alpha=0.90`, empirical pooled coverage) | Raw `78.35%` -> ESCA **`90.88%`** (Winkler `1.0150`; Split `90.52%`, `1.0081`); `alpha=0.30`: `71.72%` coverage, `97.28%` defer / `2.72%` recommend / `0.00%` exclude |
| **Stage 4** (clean `N=51` sites) | Hygiene-audited NSGA-II (`w_max=0.45`, no zero-stress imputation) | ESCA: realized survival `0.6084`, P10 `0.3604`, Rao `0.4919`, stress `1.7241`, point shortfall `0.1014` (Top-1 `0.1652`); differences vs Point NSGA-II were non-significant across all four tested metrics (`p=0.0847` to `0.7776`) |
| **Auxiliary** (within-cohort) | Equal-parity individual-tree benchmarks | ForestInnov (`n=21,608`): `+Species OHE` LogReg `AUC=0.8556` / `ECE=0.0366` beats GPBoost `0.8086` / `0.09558` / `0.0444`; Western Ghats (`n=4,288` of `5,379`): GPBoost `Brier=0.18480`, `LogLoss=0.54635`, `ECE=0.0287`; Wet Tropics AU (`n=6,657`, `25` CSV codes; source abstract states `24`): GPBoost `AUROC=0.6616`, `Brier=0.22598`, `LogLoss=0.64258`, `ECE=0.0441` |

---

## Citation & License
Project-authored software and documentation in this repository are licensed under the MIT License (`LICENSE`). Third-party datasets and data-derived inputs are not relicensed by this notice; their source-specific terms and attribution requirements are listed above and in [`ml/esca/source_manifest.json`](ml/esca/source_manifest.json). The processed inputs, checksums, code, and analysis artifacts are provided to support reproducible scientific evaluation.
