"""Reproducible end-to-end ESCA-Restore experiment orchestrator (Stages 0-4 + tables/figures)."""

from __future__ import annotations

import json
import time
from typing import Any

from ml.esca.config import ARTIFACTS_DIR, ensure_directories, write_json
from ml.esca.generate_publication_artifacts import generate_all
from ml.esca.stage0_evidential_dst import run_stage0_benchmark
from ml.esca.stage2_survival_models import run_auxiliary_cohort_validation, run_stage2_and_3_banin
from ml.esca.stage4_portfolio_opt import run_stage4_portfolio_benchmark


def run_all_esca_experiments() -> dict[str, Any]:
    """Execute Stage 0, Stages 2-3, auxiliary external cohorts, Stage 4 portfolio, and figure/table generators."""
    ensure_directories()
    t0 = time.time()

    print("[1/5] Running Stage 0 Trained Evidential Neural DST benchmark...", flush=True)
    st0 = run_stage0_benchmark()

    print("[2/5] Running Stages 2-3 Banin ESCA-GPBoost + Spatial/Study/LOCO CV + Conformal AOA...", flush=True)
    st23 = run_stage2_and_3_banin()

    print("[3/5] Running Auxiliary external cohort validation (ForestInnov + Western Ghats)...", flush=True)
    aux = run_auxiliary_cohort_validation()

    print("[4/5] Running Stage 4 Conformal-LCB NSGA-II multi-species portfolio benchmark...", flush=True)
    st4 = run_stage4_portfolio_benchmark()

    print("[5/5] Generating publication LaTeX tables and vector SVG/PNG figures...", flush=True)
    pub = generate_all()

    elapsed = round(time.time() - t0, 2)
    summary = {
        "elapsed_seconds": elapsed,
        "stage0_models": st0["box_cv_osm_fusion_models"],
        "stage0_calibrated_lgbm_baselines": st0.get("calibrated_lgbm_baselines", {}),
        "stage0_independent_3channel": st0["independent_10m_worldcover_truth_benchmark"],
        "stage0_disagreement_3ch": st0["independent_10m_worldcover_truth_benchmark"]["disagreement_localization_3channel"],
        "stage0_mask_free_3ch": st0["mask_free_soilgrids_sensitivity"],
        "stage0_conflict_4ch_sanity": st0["cross_sensor_disagreement_localization"],
        "banin_spatial_models": st23["spatial_block_cv"]["models"],
        "banin_study_models": st23["study_group_cv"]["models"],
        "banin_loco_models": st23["loco_country_cv"]["models"],
        "banin_wilcoxon_vs_proposed": st23["spatial_block_cv"]["paired_site_wilcoxon_vs_proposed"],
        "stage3_conformal_block4_alpha10": st23["stage3_conformal_spatial_block4"]["alpha_0.1"]["methods"],
        "stage3_conformal_pooled_5fold": st23["stage3_conformal_pooled_5fold"].get("methods", {}),
        "stage3_alpha_frontier_pooled": st23.get("stage3_alpha_frontier_pooled", {}),
        "stage3_conformal_loco_india": st23["stage3_conformal_loco_india"].get("methods", {}),
        "stage4_hygiene_audit": st4.get("hygiene_audit", {}),
        "stage4_portfolio": st4["strategies"],
        "stage4_wilcoxon_vs_esca": st4.get("wilcoxon_vs_esca", {}),
        "stage4_duration_matched": st4.get("duration_matched_subset", {}),
        "auxiliary": aux,
        "publication_artifacts": pub,
    }
    write_json(ARTIFACTS_DIR / "esca_master_summary.json", summary)
    print(f"Completed all ESCA experiments in {elapsed}s.", flush=True)
    return summary


if __name__ == "__main__":
    res = run_all_esca_experiments()
    print(json.dumps({"elapsed_seconds": res["elapsed_seconds"]}, indent=2))
