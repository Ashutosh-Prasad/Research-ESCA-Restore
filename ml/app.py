"""
app.py — Python Flask ML Microservice for ESCA-Restore
Smart Land Analysis & Plantation Optimization System

Fail-closed inference microservice backed strictly by SHA-256 verified ESCA-Restore artifacts:
  POST /esca/screen             -> Stage 0 3-Ch Prior + Live EO Evidential Neural DST screening
  POST /esca/predict-survival   -> Stage 2+3 ESCA-GPBoost Beta-Binomial + AOA Dissimilarity + Conformal 90% UQ
  POST /esca/optimize-portfolio -> Stage 4 Conformal-LCB NSGA-II multi-species allocation
  POST /plantability            -> Delegates to Stage 0 Evidential Neural DST (zero heuristic rule fallback)
  POST /predict                 -> Delegates to ESCA-GPBoost Beta-Binomial survival scoring (0..100 scale)
  POST /cluster                 -> De Martonne ecoclimatic aridity + AOA applicability regime assignment
  GET  /health                  -> Service readiness & runtime integrity status
  GET  /accuracy                -> Verified out-of-distribution CV metrics from esca_master_summary.json
"""

from __future__ import annotations

import json
import math
import os
import sys
from pathlib import Path
from typing import Any

from flask import Flask, jsonify, request

PROJECT_ROOT = Path(__file__).resolve().parent.parent
if str(PROJECT_ROOT) not in sys.path:
    sys.path.insert(0, str(PROJECT_ROOT))

from ml.esca.config import ARTIFACTS_DIR
from ml.esca.esca_inference import EscaRuntimeBundle, RUNTIME_DIR
from ml.esca.terrain_climate_math import de_martonne_aridity

app = Flask(__name__)

esca_bundle: EscaRuntimeBundle | None = None
MODELS_READY = False
LOAD_ERROR: str | None = None


def initialize_runtime(runtime_dir: Path = RUNTIME_DIR) -> bool:
    """Load and SHA-256 verify trained ESCA-Restore models."""
    global esca_bundle, MODELS_READY, LOAD_ERROR
    try:
        esca_bundle = EscaRuntimeBundle(runtime_dir=runtime_dir)
        MODELS_READY = True
        LOAD_ERROR = None
        print(
            f"OK: ESCA-Restore runtime loaded ({len(esca_bundle.species_db)} species indexed, "
            f"q90={esca_bundle.manifest.get('conformal_q90')})."
        )
    except Exception as exc:
        esca_bundle = None
        MODELS_READY = False
        LOAD_ERROR = str(exc)
        print(f"WARNING: ESCA-Restore runtime fail-closed: {exc}")
    return MODELS_READY


initialize_runtime()


def require_fields(data: dict[str, Any] | None, fields: list[str]) -> tuple[bool, str | None]:
    if not isinstance(data, dict):
        return False, "JSON object body required"
    missing = [f for f in fields if f not in data or data[f] is None]
    if missing:
        return False, f"Missing required fields: {missing}"
    return True, None


def _fail_closed_response():
    return jsonify({
        "error": LOAD_ERROR or "ESCA-Restore verified artifacts not loaded. Service is fail-closed.",
        "modelsReady": False,
    }), 503


@app.route("/esca/screen", methods=["POST"])
@app.route("/plantability", methods=["POST"])
def esca_screen():
    """Stage 0 Evidential Neural DST surface screening, conflict K, and vacuity."""
    if not MODELS_READY or esca_bundle is None:
        return _fail_closed_response()

    data = request.get_json(force=True, silent=True)
    if not isinstance(data, dict):
        return jsonify({"error": "Invalid JSON body"}), 400

    try:
        res = esca_bundle.screen_stage0(data)
        decision = res["surfaceDecision"]
        if decision == "PLANTABLE":
            surface_type = "PLANTABLE"
        elif decision == "AUDIT_CONFLICT":
            surface_type = "UNCERTAIN_AUDIT"
        else:
            surface_type = "NON_PLANTABLE"
        return jsonify({
            **res,
            "surfaceType": surface_type,
        })
    except Exception as exc:
        return jsonify({"error": f"Stage 0 DST screening failed: {exc}"}), 500


@app.route("/esca/predict-survival", methods=["POST"])
def esca_predict_survival():
    """Stage 2+3 calibrated Beta-Binomial survival probability, 90% conformal bounds, and AOA gate."""
    if not MODELS_READY or esca_bundle is None:
        return _fail_closed_response()

    data = request.get_json(force=True, silent=True)
    if not isinstance(data, dict):
        return jsonify({"error": "Invalid JSON body"}), 400

    species_name = str(data.get("speciesName") or data.get("plantName") or "").strip()
    if not species_name:
        return jsonify({"error": "Missing required field: 'speciesName' or 'plantName'"}), 400

    duration_months = float(data.get("durationMonths") or data.get("duration_months") or 24.0)
    try:
        res = esca_bundle.predict_species_survival(data, species_name=species_name, duration_months=duration_months)
        return jsonify({
            **res,
            "mlScore": res["survivalScore100"],
        })
    except Exception as exc:
        return jsonify({"error": f"Survival inference failed: {exc}"}), 500


@app.route("/esca/optimize-portfolio", methods=["POST"])
def esca_optimize_portfolio():
    """Stage 4 Conformal-LCB NSGA-II multi-species allocation optimization."""
    if not MODELS_READY or esca_bundle is None:
        return _fail_closed_response()

    data = request.get_json(force=True, silent=True)
    if not isinstance(data, dict):
        return jsonify({"error": "Invalid JSON body"}), 400

    candidate_species = data.get("candidateSpecies")
    if candidate_species is not None and (
        not isinstance(candidate_species, list)
        or not candidate_species
        or any(not isinstance(species, str) or not species.strip() for species in candidate_species)
    ):
        return jsonify({"error": "candidateSpecies must be a non-empty list of species names"}), 400
    try:
        raw_w_max = data.get("wMax", 0.45)
        raw_duration_months = data.get("durationMonths", 24.0)
        if isinstance(raw_w_max, bool) or isinstance(raw_duration_months, bool):
            raise ValueError("Boolean values are not valid numeric inputs")
        w_max = float(raw_w_max)
        duration_months = float(raw_duration_months)
    except (TypeError, ValueError, OverflowError) as exc:
        return jsonify({"error": f"Invalid portfolio numeric input: {exc}"}), 400
    if not math.isfinite(w_max) or not 0.0 < w_max <= 1.0:
        return jsonify({"error": "wMax must be finite and in the interval (0, 1]"}), 400
    if not math.isfinite(duration_months) or duration_months <= 0.0:
        return jsonify({"error": "durationMonths must be finite and greater than zero"}), 400
    try:
        res = esca_bundle.optimize_portfolio(
            site_env=data,
            candidate_species=candidate_species,
            w_max=w_max,
            duration_months=duration_months,
        )
        return jsonify(res)
    except ValueError as exc:
        return jsonify({"error": f"Invalid portfolio request: {exc}"}), 422
    except Exception as exc:
        app.logger.exception("Portfolio optimization failed")
        return jsonify({"error": f"Portfolio optimization failed: {exc}"}), 500


@app.route("/predict", methods=["POST"])
def predict():
    """
    Compatible suitability/survival endpoint backed strictly by ESCA-GPBoost Beta-Binomial.
    Accepts optional speciesName/plantName (defaults to Tectona grandis reference species when unspecified).
    """
    if not MODELS_READY or esca_bundle is None:
        return _fail_closed_response()

    data = request.get_json(force=True, silent=True)
    ok, err = require_fields(data, ["temperature", "rainfall", "slope", "vegetationIndex"])
    if not ok:
        return jsonify({"error": err}), 400

    species_name = str(data.get("speciesName") or data.get("plantName") or "Tectona grandis").strip()
    duration_months = float(data.get("durationMonths") or 24.0)
    try:
        res = esca_bundle.predict_species_survival(data, species_name=species_name, duration_months=duration_months)
        return jsonify({
            "mlScore": res["survivalScore100"],
            **res,
        })
    except Exception as exc:
        return jsonify({"error": f"Prediction failed: {exc}"}), 500


@app.route("/cluster", methods=["POST"])
def cluster():
    """
    Assigns physically interpretable ecoclimatic De Martonne + terrain + AOA applicability regime
    using standardized bioclimatic/AOA stratification.
    """
    if not MODELS_READY or esca_bundle is None:
        return _fail_closed_response()

    data = request.get_json(force=True, silent=True)
    ok, err = require_fields(data, ["temperature", "rainfall", "slope"])
    if not ok:
        return jsonify({"error": err}), 400

    try:
        temp = float(data["temperature"])
        rain = float(data["rainfall"])
        slope = float(data["slope"])
        ai_dm = de_martonne_aridity(rain, temp)

        species_name = str(data.get("speciesName") or data.get("plantName") or "Tectona grandis").strip()
        surv = esca_bundle.predict_species_survival(data, species_name=species_name)

        if slope >= 20.0:
            cid, label = 3, "Steep-Montane-Erosion-Sensitive"
        elif ai_dm < 20.0:
            cid, label = 1, "Arid-Drought-Stressed"
        elif ai_dm < 35.0:
            cid, label = 2, "Semi-Arid-SubHumid-Transitional"
        else:
            cid, label = 0, "Humid-Tropical-High-Moisture"

        return jsonify({
            "clusterId": cid,
            "clusterLabel": label,
            "deMartonneAridity": round(ai_dm, 3),
            "aoaDissimilarityIndex": surv["aoaDissimilarityIndex"],
            "insideAoa": surv["insideAoa"],
        })
    except Exception as exc:
        return jsonify({"error": f"Regime stratification failed: {exc}"}), 500


@app.route("/health", methods=["GET"])
def health():
    """Returns service health status and ESCA runtime bundle verification state."""
    return jsonify({
        "status": "UP" if MODELS_READY else "DEGRADED",
        "modelsReady": MODELS_READY,
        "escaReady": MODELS_READY,
        "speciesIndexed": len(esca_bundle.species_db) if esca_bundle is not None else 0,
        "conformalQ90": esca_bundle.manifest.get("conformal_q90") if esca_bundle is not None else None,
        "aoaThresholdDi": esca_bundle.manifest.get("aoa_threshold_di") if esca_bundle is not None else None,
        "endpoints": [
            "/esca/screen",
            "/esca/predict-survival",
            "/esca/optimize-portfolio",
            "/plantability",
            "/predict",
            "/cluster",
            "/health",
            "/accuracy",
        ],
    })


@app.route("/accuracy", methods=["GET"])
def accuracy():
    """Returns verified Stage 0-4 out-of-distribution metrics from ESCA-Restore experiment artifacts."""
    summary_path = ARTIFACTS_DIR / "esca_master_summary.json"
    st0_path = ARTIFACTS_DIR / "stage0_evidential_dst_results.json"
    if not summary_path.exists():
        return jsonify({"error": "No verified ESCA-Restore summary artifact found."}), 404

    try:
        summary = json.loads(summary_path.read_text(encoding="utf-8"))
        st0_detail = json.loads(st0_path.read_text(encoding="utf-8")) if st0_path.exists() else {}
    except Exception as exc:
        return jsonify({"error": f"Could not read ESCA summary: {exc}"}), 500

    panel_b = st0_detail.get("independent_10m_worldcover_truth_benchmark", {})
    nc_dst = panel_b.get("evidential_neural_dst_3channel", {})
    st0_conf_3ch = panel_b.get("disagreement_localization_3channel", {})
    panel_c_mf = st0_detail.get("mask_free_soilgrids_sensitivity", {}).get("c1_3ch_no_soil_masks", {})
    gpb_sb = summary.get("banin_spatial_models", {}).get("esca_gpboost_betabinomial", {})
    gpb_sg = summary.get("banin_study_models", {}).get("esca_gpboost_betabinomial", {})
    gpb_loco = summary.get("banin_loco_models", {}).get("esca_gpboost_betabinomial", {})
    st3 = summary.get("stage3_conformal_block4_alpha10", {}).get("aoa_spatial_conformal", {})
    st4 = summary.get("stage4_portfolio", {}).get("esca_conformal_nsga2_wmax45", {})

    st23_path = ARTIFACTS_DIR / "stage2_3_banin_results.json"
    st23_detail = json.loads(st23_path.read_text(encoding="utf-8")) if st23_path.exists() else {}
    banin_rows = int(st23_detail.get("rows", 3377))
    st0_rows = int(st0_detail.get("rows", 9935))

    return jsonify({
        "framework": "ESCA-Restore",
        "modelsReady": MODELS_READY,
        "baninCohorts": banin_rows,
        "stage0Points": st0_rows,
        "meetsThreshold": bool(MODELS_READY and float(gpb_sb.get("weighted_brier", 1.0)) < 0.08),
        "stage0NonCircular": {
            "macroF1": nc_dst.get("macro_f1"),
            "hazardFpr": nc_dst.get("hazard_fpr"),
            "brier": nc_dst.get("brier"),
            "ece": nc_dst.get("ece"),
            "conflictDisagreementAuroc": st0_conf_3ch.get("auroc_dst_conflict_ignorance"),
            "nonCommitmentAuroc": st0_conf_3ch.get("auroc_dst_non_commitment"),
            "maskFree3ChMacroF1": panel_c_mf.get("evidential_neural_dst_mask_free_3ch", {}).get("macro_f1"),
            "maskFree3ChConflictDisagreementAuroc": panel_c_mf.get("disagreement_localization_mask_free_3ch", {}).get("auroc_dst_conflict_ignorance"),
        },
        "stage2Survival": {
            "spatialBlockWeightedBrier": gpb_sb.get("weighted_brier"),
            "spatialBlockSpearmanRho": gpb_sb.get("spearman_rho"),
            "studyGroupWeightedBrier": gpb_sg.get("weighted_brier"),
            "studyGroupSpearmanRho": gpb_sg.get("spearman_rho"),
            "locoWeightedBrier": gpb_loco.get("weighted_brier"),
        },
        "stage3Conformal90": {
            "cohort": "Spatial Block 4 (alpha=0.10, n=808)",
            "marginalCoverage": st3.get("marginal_coverage"),
            "insideAoaCoverage": st3.get("inside_aoa_coverage"),
            "outsideAoaCoverage": st3.get("outside_aoa_coverage"),
            "meanWidth": st3.get("mean_width"),
            "pooled5FoldCoverage": st23_detail.get("stage3_conformal_pooled_5fold", {}).get("methods", {}).get("aoa_spatial_conformal", {}).get("marginal_coverage"),
        },
        "stage4Portfolio": {
            "meanRealizedSurvival": st4.get("mean_realized_survival"),
            "p10WorstSiteSurvival": st4.get("p10_worst_site_realized_survival"),
            "meanRaoDiversity": st4.get("mean_rao_trait_diversity"),
            "meanClimateExtremeStress": st4.get("mean_climate_extreme_stress"),
        },
    })


if __name__ == "__main__":
    print("Starting ESCA-Restore ML Service on port 5000...")
    app.run(host="0.0.0.0", port=5000, debug=False)
