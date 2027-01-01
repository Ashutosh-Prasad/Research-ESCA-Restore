# Data Licences and Third-Party Attributions

The MIT License in `LICENSE` applies **strictly to original source code** in this repository. It does **not** relicense third-party datasets, derived databases, or enriched feature tables tracked in Git (`ml/plantability_dataset.csv`, `ml/esca/processed/*.parquet`, `ml/artifacts/esca/*_oof_predictions.parquet`, and `ml/artifacts/esca/runtime/esca_species_db.json`). Each derived file remains governed by the licence(s) of its upstream source(s) listed below.

## Tracked Derived Data Licences & Modifications

| Repository File(s) | Upstream Source(s) | Applicable Licence | Modifications Made |
|---|---|---|---|
| `ml/plantability_dataset.csv`, `ml/esca/processed/stage0_eo_plantability.parquet` | OpenStreetMap (ODbL 1.0), ESA WorldCover 10m (CC BY 4.0), JRC GSW (Copernicus Open), Copernicus GLO-30 DEM, ISRIC SoilGrids v2.0 (CC BY 4.0), CHELSA v2.1 (CC0), NASA POWER | **ODbL 1.0 (Share-Alike)** for the OSM-derived database elements; upstream licences retained for fused EO columns | Spatial join of EO covariates, land-cover/water proxy labels, and SoilGrids missingness flags |
| `ml/esca/processed/banin_enriched_cohorts.parquet`, `ml/artifacts/esca/banin_oof_predictions.parquet` | Banin et al. (2023) `10.5285/935781e1-9119-4673-bd09-3fc76ae627d5` + TreeGOER + EO covariates | **Open Government Licence v3.0 (OGL-UK-3.0)** / CC BY 4.0 | Taxonomic normalization, TreeGOER niche margins, EO joins, spatial block assignments, and OOF predictions |
| `ml/esca/processed/treegoer_matched_envelopes.parquet`, `ml/artifacts/esca/runtime/esca_species_db.json` | TreeGOER (2024.07) `10.5281/zenodo.13132613` | **CC BY 4.0** | Filtered/indexed to 752 matched woody taxa with derived extreme-quantile summaries |
| `ml/esca/processed/forestinnov_enriched.parquet` | ForestInnov (2025) `10.5281/zenodo.17045265` + TreeGOER + EO covariates | **CC BY 4.0** | Harmonized column names, plot-group CV folds, and EO/niche joins |
| `ml/esca/processed/western_ghats_enriched.parquet` | Western Ghats (2024) `10.5281/zenodo.10630501` + Anamalai Traits (2024) `10.5281/zenodo.10643064` | **CC BY 4.0** | Month-12 survival filtering (`4,288` of `5,379` rows) and species trait join |
| `ml/esca/processed/charles_2018_enriched.parquet`, `ml/esca/processed/charles_2018_traits.parquet` | Charles et al. (2018) `10.5061/dryad.t1rv6` (Zenodo mirror `4963776`) | **CC0 1.0 Universal** | Month-31 harmonization and trait join |

*(Unused `acacia_koa_surv.parquet` and `acacia_koa_geo.parquet` files from `10.5281/zenodo.25217466` were removed from the `esca-restore` release because they are not evaluated in the manuscript benchmarks.)*

## Mandatory Verbatim Attributions

- **OpenStreetMap:** `© OpenStreetMap contributors` — data available under the Open Database License (ODbL) 1.0 (`https://www.openstreetmap.org/copyright`).
- **Banin et al. (2023) & Sebangau Summary (taxonomy-only):** `Contains public sector information licensed under the Open Government Licence v3.0.` (NERC EDS Environmental Information Data Centre: `10.5285/935781e1-9119-4673-bd09-3fc76ae627d5` and `10.5285/23e48f2b-cdd9-49bf-8048-f17771d72d9b`).
- **Copernicus GLO-30 DEM:** `Produced using Copernicus WorldDEM-30 © DLR e.V. 2010–2014 and © Airbus Defence and Space GmbH 2014–2018 provided under COPERNICUS by the European Union and ESA; all rights reserved.` The European Commission and ESA assume no liability for the use or accuracy of Copernicus data.
- **ESA WorldCover 10m:** `© ESA WorldCover project 2021 / Contains modified Copernicus Sentinel data (2021) processed by ESA WorldCover consortium.` Licensed under **CC BY 4.0** (`10.5281/zenodo.7254221`).
- **JRC Global Surface Water:** `Source: EC JRC/Google` (Pekel et al., *Nature*, 2016, `10.1038/nature20584`).
- **ISRIC SoilGrids v2.0:** Poggio et al. (*SOIL*, 2021, `10.5194/soil-7-217-2021`), licensed under **CC BY 4.0**.
- **TreeGOER, ForestInnov, Western Ghats, Anamalai Traits:** Licensed under **CC BY 4.0** (`10.5281/zenodo.13132613`, `10.5281/zenodo.17045265`, `10.5281/zenodo.10630501`, `10.5281/zenodo.10643064`).
- **Charles et al. (2018), Eastern Himalaya (Borawake et al., 2022, taxonomy-only), CHELSA v2.1:** Licensed under **CC0 1.0 Universal** (`10.5061/dryad.t1rv6`, `10.5061/dryad.qrfj6q5hr`, `10.5194/essd-14-5573-2022`).
- **NASA POWER:** Public domain (`https://power.larc.nasa.gov/`).
