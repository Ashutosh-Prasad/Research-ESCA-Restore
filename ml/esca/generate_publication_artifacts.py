"""Generate publication-grade vector figures (SVG/PNG) and LaTeX tables strictly from verified ESCA JSON/Parquet outputs."""

from __future__ import annotations

from decimal import Decimal, ROUND_HALF_UP
import json
import shutil
from pathlib import Path
from typing import Any

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
from matplotlib.patches import FancyBboxPatch
import numpy as np
import pandas as pd
from scipy.stats import norm

from ml.esca.config import ARTIFACTS_DIR, FIGURES_DIR, ML_DIR, PROJECT_ROOT, TABLES_DIR, ensure_directories

MANUSCRIPT_DIR = PROJECT_ROOT / "Research" / "manuscript"
MANUSCRIPT_TABLES_DIR = MANUSCRIPT_DIR / "tables"
MANUSCRIPT_FIGURES_DIR = MANUSCRIPT_DIR / "figures"


def _tex_escape(s: str) -> str:
    return s.replace("_", "\\_").replace("%", "\\%").replace("&", "\\&")


def _fmt(val: float | None, best_val: float | None, decimals: int = 4, tol: float = 1e-9) -> str:
    if val is None:
        return "--"
    s = f"{val:.{decimals}f}"
    if best_val is not None and abs(val - best_val) <= tol:
        return f"\\textbf{{{s}}}"
    return s


def _best_dict(rows: list[dict[str, Any]], specs: list[tuple[str, bool]]) -> dict[str, float | None]:
    """Compute column-wise best (min or max) across a list of metric dicts."""
    best: dict[str, float | None] = {}
    for col, lower_better in specs:
        vals = [r.get(col) for r in rows if r.get(col) is not None]
        if not vals:
            best[col] = None
        else:
            best[col] = min(vals) if lower_better else max(vals)
    return best


def _mirror_to_manuscript(files: list[Path], dest_dir: Path) -> None:
    dest_dir.mkdir(parents=True, exist_ok=True)
    for src in files:
        shutil.copy2(src, dest_dir / src.name)


def generate_latex_tables() -> list[str]:
    """Generate publication-ready booktabs LaTeX tables strictly from computed JSON artifacts."""
    ensure_directories()
    TABLES_DIR.mkdir(parents=True, exist_ok=True)
    MANUSCRIPT_TABLES_DIR.mkdir(parents=True, exist_ok=True)
    for stale_name in ("table_3_ablations_and_conformal.tex", "table_4_portfolio_and_external.tex"):
        for d in (TABLES_DIR, MANUSCRIPT_TABLES_DIR):
            sp = d / stale_name
            if sp.exists():
                sp.unlink()

    generated_paths: list[Path] = []

    st0 = json.loads((ARTIFACTS_DIR / "stage0_evidential_dst_results.json").read_text(encoding="utf-8"))
    st23 = json.loads((ARTIFACTS_DIR / "stage2_3_banin_results.json").read_text(encoding="utf-8"))
    st4 = json.loads((ARTIFACTS_DIR / "stage4_portfolio_results.json").read_text(encoding="utf-8"))
    aux = json.loads((ARTIFACTS_DIR / "stage2_auxiliary_cohorts.json").read_text(encoding="utf-8"))
    ing_path = ARTIFACTS_DIR / "data_ingestion_audit.json"
    if not ing_path.exists():
        ing_path = ML_DIR / "artifacts" / "esca" / "data_ingestion_audit.json"
    ing = json.loads(ing_path.read_text(encoding="utf-8"))

    # ------------------------------------------------------------------
    # Table 1: Stage 0 Cross-Modal Screening & Non-Circular Verification
    # ------------------------------------------------------------------
    t1_specs = [
        ("macro_f1", False),
        ("balanced_acc", False),
        ("roc_auc", False),
        ("hazard_fpr", True),
        ("brier", True),
        ("ece", True),
    ]
    model_labels_0a = [
        ("fixed_vote_reference_075_085_090", "Fixed-Vote Reference (0.75/0.85/0.90)"),
        ("physical_eo_soil_climate_only_lgbm", "EO + SoilGrids + DEM Only (LightGBM)"),
        ("early_concat_mlp", "Early-Concatenation MLP (4 Channels)"),
        ("early_concat_lgbm", "Early-Concatenation LightGBM (4 Channels)"),
        ("evidential_neural_dst_conflict_to_ignorance", "Evidential Neural DST (Ignorance-Redist.)"),
        ("evidential_neural_dst_dempster", "ESCA Evidential Neural DST (Dempster, 4-Ch)"),
    ]
    rows_0a = [st0["box_cv_osm_fusion_models"][k] for k, _ in model_labels_0a]
    best_0a = _best_dict(rows_0a, t1_specs)

    t1_lines = [
        "\\begin{table*}[t]",
        "\\centering",
        "\\small",
        "\\caption{Stage 0 Geospatial Surface Screening under 4-Fold City-Box Spatial GroupKFold (12 Indian Cities, $N=" + str(st0["rows"]) + "$) and Non-Circular 10m ESA WorldCover Verification.}",
        "\\label{tab:stage0_dst}",
        "\\resizebox{\\textwidth}{!}{%",
        "\\begin{tabular}{lcccccc}",
        "\\toprule",
        "Model / Baseline & Macro-F1 $\\uparrow$ & Balanced Acc. $\\uparrow$ & ROC-AUC $\\uparrow$ & Hazard FPR $\\downarrow$ & Brier $\\downarrow$ & ECE $\\downarrow$ \\\\",
        "\\midrule",
        "\\multicolumn{7}{l}{\\textit{Panel A: 4-Channel OSM Label Consistency Sanity Check (Includes Direct WorldCover Channels)}} \\\\",
    ]
    for (key, label), m in zip(model_labels_0a, rows_0a):
        t1_lines.append(
            f"{_tex_escape(label)} & {_fmt(m['macro_f1'], best_0a['macro_f1'])} & "
            f"{_fmt(m['balanced_acc'], best_0a['balanced_acc'])} & {_fmt(m['roc_auc'], best_0a['roc_auc'])} & "
            f"{_fmt(m['hazard_fpr'], best_0a['hazard_fpr'])} & {_fmt(m['brier'], best_0a['brier'])} & "
            f"{_fmt(m['ece'], best_0a['ece'])} \\\\"
        )

    wc = st0.get("independent_10m_worldcover_truth_benchmark", {})
    if wc:
        model_labels_0b = [
            ("raw_osm_tag_agreement", "Raw OSM Surface Tags Only"),
            ("mlp_osm_soil_climate", "MLP (OSM + SoilGrids + DEM/Climate)"),
            ("lgbm_osm_soil_climate", "LightGBM (OSM + SoilGrids + DEM/Climate)"),
            ("evidential_neural_dst_3channel", "ESCA 3-Ch Evidential Neural DST (Proposed)"),
        ]
        avail_0b = [(k, lbl, wc[k]) for k, lbl in model_labels_0b if k in wc]
        best_0b = _best_dict([m for _, _, m in avail_0b], t1_specs)
        t1_lines.extend([
            "\\midrule",
            f"\\multicolumn{{7}}{{l}}{{\\textit{{Panel B: Non-Circular 10m ESA WorldCover + JRC GSW Verification ($n={wc.get('comparable_rows', 0)}$; WorldCover/JRC Inputs Excluded)}}}} \\\\",
        ])
        for _, wlabel, wm in avail_0b:
            t1_lines.append(
                f"{_tex_escape(wlabel)} & {_fmt(wm['macro_f1'], best_0b['macro_f1'])} & "
                f"{_fmt(wm['balanced_acc'], best_0b['balanced_acc'])} & {_fmt(wm['roc_auc'], best_0b['roc_auc'])} & "
                f"{_fmt(wm['hazard_fpr'], best_0b['hazard_fpr'])} & {_fmt(wm['brier'], best_0b['brier'])} & "
                f"{_fmt(wm['ece'], best_0b['ece'])} \\\\"
            )

    pc = st0.get("mask_free_soilgrids_sensitivity", {})
    pc1 = pc.get("c1_3ch_no_soil_masks", {})
    pc2 = pc.get("c2_2ch_osm_climate_only", {})
    if pc1:
        c_rows = [
            ("MLP (Mask-Free 3-Ch)", pc1["mlp_mask_free_3ch"]),
            ("LightGBM (Mask-Free 3-Ch)", pc1["lgbm_mask_free_3ch"]),
            ("ESCA 3-Ch DST (Mask-Free)", pc1["evidential_neural_dst_mask_free_3ch"]),
        ]
        if pc2:
            c_rows.extend([
                ("MLP (2-Ch OSM+Climate/DEM)", pc2["mlp_2ch"]),
                ("LightGBM (2-Ch OSM+Climate/DEM)", pc2["lgbm_2ch"]),
                ("ESCA 2-Ch DST (OSM+Climate/DEM)", pc2["evidential_neural_dst_2ch"]),
            ])
        best_c = _best_dict([m for _, m in c_rows], t1_specs)
        t1_lines.extend([
            "\\midrule",
            f"\\multicolumn{{7}}{{l}}{{\\textit{{Panel C: Strict SoilGrids Mask-Free Sensitivity ($n={pc.get('comparable_rows', 0)}$; No soil\\_masked\\_flag or Soil NaN Masks)}}}} \\\\",
        ])
        for clbl, cm in c_rows:
            t1_lines.append(
                f"{_tex_escape(clbl)} & {_fmt(cm['macro_f1'], best_c['macro_f1'])} & "
                f"{_fmt(cm['balanced_acc'], best_c['balanced_acc'])} & {_fmt(cm['roc_auc'], best_c['roc_auc'])} & "
                f"{_fmt(cm['hazard_fpr'], best_c['hazard_fpr'])} & {_fmt(cm['brier'], best_c['brier'])} & "
                f"{_fmt(cm['ece'], best_c['ece'])} \\\\"
            )

    dis = st0.get("cross_sensor_disagreement_localization", {})
    dis3 = wc.get("disagreement_localization_3channel", {})
    dis_c1 = pc1.get("disagreement_localization_mask_free_3ch", {}) if pc1 else {}
    dis_c2 = pc2.get("disagreement_localization_2ch", {}) if pc2 else {}
    notes_t1: list[str] = []
    if dis:
        notes_t1.append(
            f"Panel A (4-ch) OSM-vs-WorldCover Disagreement AUROC: DST Non-Commitment $= {dis.get('auroc_dst_non_commitment', 0):.4f}$, "
            f"Conflict/Ignorance $= {dis.get('auroc_dst_conflict_ignorance', 0):.4f}$ vs. "
            f"MLP Entropy $= {dis.get('auroc_mlp_entropy_proxy', 0):.4f}$, LGBM Entropy $= {dis.get('auroc_lgbm_entropy_proxy', 0):.4f}$ "
            f"($n={dis.get('disagreement_count', 0)}/{dis.get('total_comparable', 0)}$)."
        )
    if dis3:
        notes_t1.append(
            f"Panel B (3-ch w/ masks) Disagreement AUROC: DST Conflict/Ignorance $= {dis3.get('auroc_dst_conflict_ignorance', 0):.4f}$, "
            f"Non-Commitment $= {dis3.get('auroc_dst_non_commitment', 0):.4f}$ vs. "
            f"MLP $= {dis3.get('auroc_mlp_entropy_proxy', 0):.4f}$, LGBM $= {dis3.get('auroc_lgbm_entropy_proxy', 0):.4f}$."
        )
    if dis_c1:
        notes_t1.append(
            f"Panel C1 (mask-free 3-ch): DST C/I $= {dis_c1.get('auroc_dst_conflict_ignorance', 0):.4f}$, "
            f"NC $= {dis_c1.get('auroc_dst_non_commitment', 0):.4f}$ vs. "
            f"LGBM $= {dis_c1.get('auroc_lgbm_entropy_proxy', 0):.4f}$."
        )
    if dis_c2:
        notes_t1.append(
            f"Panel C2 (2-ch no SoilGrids): DST C/I $= {dis_c2.get('auroc_dst_conflict_ignorance', 0):.4f}$, "
            f"NC $= {dis_c2.get('auroc_dst_non_commitment', 0):.4f}$ vs. "
            f"LGBM $= {dis_c2.get('auroc_lgbm_entropy_proxy', 0):.4f}$."
        )
    if notes_t1:
        t1_lines.extend([
            "\\midrule",
            f"\\multicolumn{{7}}{{p{{1.02\\textwidth}}}}{{\\footnotesize {' '.join(notes_t1)}}} \\\\",
        ])
    t1_lines.extend(["\\bottomrule", "\\end{tabular}%", "}", "\\end{table*}"])
    p1 = TABLES_DIR / "table_1_stage0_dst.tex"
    p1.write_text("\n".join(t1_lines), encoding="utf-8")
    generated_paths.append(p1)

    # ------------------------------------------------------------------
    # Table 2: Stage 2 Multi-Regime Survival Benchmark (Equal cap=25 Weights)
    # ------------------------------------------------------------------
    b_info = ing["banin_enriched_cohorts"]
    n_named_spp = ing["taxonomic_reconciliation"]["dataset_match_coverage"]["banin"]["total_unique_binomials"]
    model_labels_2 = [
        ("null_mean", "Null Weighted Mean"),
        ("binomial_glm_ridge", "Regularized Binomial GLM"),
        ("random_forest", "Random Forest"),
        ("rfsp_hengl2018", "RFsp \\cite{hengl2018rfsp}"),
        ("lightgbm_flat", "LightGBM (CrossEntropy)"),
        ("lightgbm_flat_clip02_98", "LightGBM (Clipped [0.02, 0.98])"),
        ("xgboost_logistic", "XGBoost (Logistic)"),
        ("catboost_crossentropy", "CatBoost (CrossEntropy)"),
        ("tabular_resnet_pytorch", "PyTorch TabularResNet"),
        ("monotonic_lgbm_a1_no_gp", "Monotonic LightGBM (A1: No Hier. RE)"),
        ("monotonic_lgbm_clip02_98", "Monotonic LightGBM (Clipped [0.02, 0.98])"),
        ("esca_gpboost_binomial", "ESCA-GPBoost Binomial-Logit"),
        ("esca_gpboost_betabinomial", "ESCA-GPBoost Beta-Binomial (Proposed)"),
    ]
    model_labels_2 = [item for item in model_labels_2 if item[0] in st23["spatial_block_cv"]["models"]]
    rows_sp = [st23["spatial_block_cv"]["models"][k] for k, _ in model_labels_2]
    rows_st = [st23["study_group_cv"]["models"][k] for k, _ in model_labels_2]
    rows_lc = [st23["loco_country_cv"]["models"][k] for k, _ in model_labels_2]

    best_sp = _best_dict(rows_sp, [("weighted_brier", True), ("weighted_logloss", True), ("spearman_rho", False)])
    best_st = _best_dict(rows_st, [("weighted_brier", True), ("spearman_rho", False)])
    best_lc = _best_dict(rows_lc, [("weighted_brier", True), ("spearman_rho", False)])

    t2_lines = [
        "\\begin{table*}[t]",
        "\\centering",
        "\\footnotesize",
        "\\setlength{\\tabcolsep}{4pt}",
        f"\\caption{{Multi-Regime Out-of-Distribution Survival Evaluation on Enriched Banin et al. (2023) Cohorts ($N={st23['rows']}$, {b_info['unique_sites']} Sites, {b_info['unique_studies']} Studies, {n_named_spp} Named Binomials, {b_info['unique_countries']} Countries; Matched $w_{{\\text{{train}}}} \\in [1,25]$, $w_{{\\text{{eval}}}} \\in [1,200]$ Across All Models).}}",
        "\\label{tab:stage2_baselines}",
        "\\resizebox{\\textwidth}{!}{%",
        "\\begin{tabular}{lcccccccc}",
        "\\toprule",
        f" & \\multicolumn{{3}}{{c}}{{5-Fold Spatial Block CV}} & \\multicolumn{{2}}{{c}}{{5-Fold Study-Group CV}} & \\multicolumn{{2}}{{c}}{{LOCO ({b_info['unique_countries']} Countries)}} & \\\\",
        "\\cmidrule(lr){2-4} \\cmidrule(lr){5-6} \\cmidrule(lr){7-8}",
        "Model & wBrier $\\downarrow$ & wLogLoss $\\downarrow$ & $\\rho$ $\\uparrow$ & wBrier $\\downarrow$ & $\\rho$ $\\uparrow$ & wBrier $\\downarrow$ & $\\rho$ $\\uparrow$ & Res. Moran $I$ (Sp.) \\\\",
        "\\midrule",
    ]
    for (key, label), sp_m, st_m, lc_m in zip(model_labels_2, rows_sp, rows_st, rows_lc):
        mor = f"{sp_m['residual_moran_i']:.4f}" if sp_m.get("residual_moran_i") is not None else "--"
        disp_lbl = f"\\textbf{{{label}}}" if key == "esca_gpboost_betabinomial" else label
        t2_lines.append(
            f"{disp_lbl} & "
            f"{_fmt(sp_m['weighted_brier'], best_sp['weighted_brier'], 5)} & "
            f"{_fmt(sp_m['weighted_logloss'], best_sp['weighted_logloss'], 5)} & "
            f"{_fmt(sp_m['spearman_rho'], best_sp['spearman_rho'], 4)} & "
            f"{_fmt(st_m['weighted_brier'], best_st['weighted_brier'], 5)} & "
            f"{_fmt(st_m['spearman_rho'], best_st['spearman_rho'], 4)} & "
            f"{_fmt(lc_m['weighted_brier'], best_lc['weighted_brier'], 5)} & "
            f"{_fmt(lc_m['spearman_rho'], best_lc['spearman_rho'], 4)} & {mor} \\\\"
        )
    sp_prop = st23["spatial_block_cv"]["models"]["esca_gpboost_betabinomial"]["weighted_brier"]
    rd_prop = st23["naive_random_cv_leakage_control"]["models"]["esca_gpboost_betabinomial"]["weighted_brier"]
    ms = st23["multi_seed_stability"]
    sd_sample = ms.get("brier_std_sample_ddof1", float(np.std([m["weighted_brier"] for m in ms["per_seed"]], ddof=1)))
    t2_lines.extend([
        "\\midrule",
        f"\\multicolumn{{9}}{{p{{1.02\\textwidth}}}}{{\\footnotesize Naive Random CV wBrier $= {rd_prop:.5f}$ vs. Spatial Block wBrier $= {sp_prop:.5f}$ (optimism leakage gap $= {sp_prop - rd_prop:+.5f}$). Multi-seed 5-fold wBrier mean $\\pm$ population SD ($\\text{{ddof}}=0$) $= {ms['brier_mean']:.5f} \\pm {ms['brier_std']:.5f}$ (sample SD $= {sd_sample:.5f}$). Bold marks best metric per column.}} \\\\",
        "\\bottomrule",
        "\\end{tabular}%",
        "}",
        "\\end{table*}",
    ])
    p2 = TABLES_DIR / "table_2_stage2_survival_benchmarks.tex"
    p2.write_text("\n".join(t2_lines), encoding="utf-8")
    generated_paths.append(p2)

    # ------------------------------------------------------------------
    # Table 3: Stage 2 Component & Modality Ablations (Clean 6 Columns)
    # ------------------------------------------------------------------
    ab_map = [
        ("full_esca_gpboost", "Full ESCA-GPBoost Beta-Binomial"),
        ("A1_drop_gp_random_effects", "A1: Drop Crossed Study/Species RE (Monotonic LGBM)"),
        ("A2_drop_treegoer_margins", "A2: Drop TreeGOER Niche Margins"),
        ("A3_drop_soil_and_dem", "A3: Drop SoilGrids + DEM Derivatives"),
        ("A4_drop_exposure_duration", "A4: Drop Exposure log(months)"),
        ("A5_drop_functional_traits", "A5: Drop Functional Traits"),
    ]
    rows_ab = [st23["ablation_suite"][k] for k, _ in ab_map]
    best_ab = _best_dict(rows_ab, [("weighted_brier", True), ("weighted_logloss", True), ("weighted_mae", True), ("spearman_rho", False)])

    t3_lines = [
        "\\begin{table*}[t]",
        "\\centering",
        "\\small",
        "\\caption{Stage 2 Component and Feature-Group Ablations Under 5-Fold Spatial Block CV ($N=" + str(st23["rows"]) + "$).}",
        "\\label{tab:ablations}",
        "\\resizebox{0.94\\textwidth}{!}{%",
        "\\begin{tabular}{lccccc}",
        "\\toprule",
        "Ablation Variant & wBrier $\\downarrow$ & wLogLoss $\\downarrow$ & wMAE $\\downarrow$ & Spearman $\\rho \\uparrow$ & Res. Moran $I$ \\\\",
        "\\midrule",
    ]
    for (k, lbl), m in zip(ab_map, rows_ab):
        mor = f"{m['residual_moran_i']:.4f}" if m.get("residual_moran_i") is not None else "--"
        disp_lbl = f"\\textbf{{{lbl}}}" if k == "full_esca_gpboost" else lbl
        t3_lines.append(
            f"{disp_lbl} & "
            f"{_fmt(m['weighted_brier'], best_ab['weighted_brier'], 5)} & "
            f"{_fmt(m['weighted_logloss'], best_ab['weighted_logloss'], 5)} & "
            f"{_fmt(m['weighted_mae'], best_ab['weighted_mae'], 5)} & "
            f"{_fmt(m['spearman_rho'], best_ab['spearman_rho'], 4)} & {mor} \\\\"
        )
    t3_lines.extend(["\\bottomrule", "\\end{tabular}%", "}", "\\end{table*}"])
    p3 = TABLES_DIR / "table_3_ablations.tex"
    p3.write_text("\n".join(t3_lines), encoding="utf-8")
    generated_paths.append(p3)

    # ------------------------------------------------------------------
    # Table 4: Stage 3 Zero-Leakage Conformal Uncertainty + AOA Gating
    # ------------------------------------------------------------------
    c_specs = [
        ("marginal_coverage", False),
        ("winkler_score", True),
        ("risk_coverage_aurc", True),
    ]
    c_keys = ("raw_gaussian_var", "split_conformal", "gpvar_conformal", "aoa_spatial_conformal")
    pooled_m = st23["stage3_conformal_pooled_5fold"]["methods"]
    b4_m = st23["stage3_conformal_spatial_block4"]["alpha_0.1"]["methods"]
    in_m = st23["stage3_conformal_loco_india"].get("methods", {})

    t4_lines = [
        "\\begin{table*}[t]",
        "\\centering",
        "\\small",
        "\\caption{Stage 3 Cross-Block Leak-Isolated Uncertainty Quantification and AOA Selective Gating ($1-\\alpha=0.90$; Nested Internal Calibration Strictly Excluding Evaluated Spatial Block / Country).}",
        "\\label{tab:stage3_conformal}",
        "\\resizebox{\\textwidth}{!}{%",
        "\\begin{tabular}{lccccccc}",
        "\\toprule",
        "UQ Method & Marg. Cov. & Cov. (In-AOA) & Cov. (Out-AOA) & Mean Width & Winkler $\\downarrow$ & AURC$_{[0.2,1]}$ $\\downarrow$ & Defer \\% \\\\",
        "\\midrule",
        f"\\multicolumn{{8}}{{l}}{{\\textit{{Panel A: Pooled 5-Fold Leak-Isolated Spatial CV ($N={st23['rows']}$ Cohorts)}}}} \\\\",
    ]

    def _append_conf_panel(methods_dict: dict[str, Any]) -> None:
        rows_c = [methods_dict[k] for k in c_keys if k in methods_dict]
        best_c = _best_dict(rows_c, [("winkler_score", True), ("risk_coverage_aurc", True)])
        for mk in c_keys:
            if mk not in methods_dict:
                continue
            cm = methods_dict[mk]
            cin = f"{cm['inside_aoa_coverage']:.4f}" if cm.get("inside_aoa_coverage") is not None else "--"
            cout = f"{cm['outside_aoa_coverage']:.4f}" if cm.get("outside_aoa_coverage") is not None else "--"
            lbl = _tex_escape(cm["method"])
            if mk == "aoa_spatial_conformal":
                lbl = f"\\textbf{{{lbl}}}"
            t4_lines.append(
                f"{lbl} & {cm['marginal_coverage']:.4f} & {cin} & {cout} & {cm['mean_width']:.4f} & "
                f"{_fmt(cm['winkler_score'], best_c['winkler_score'], 4)} & "
                f"{_fmt(cm['risk_coverage_aurc'], best_c['risk_coverage_aurc'], 5)} & "
                f"{cm['three_way_defer_pct']:.2f}\\% \\\\"
            )

    _append_conf_panel(pooled_m)
    t4_lines.extend([
        "\\midrule",
        f"\\multicolumn{{8}}{{l}}{{\\textit{{Panel B: Held-Out Spatial Block 4 ($n={b4_m['aoa_spatial_conformal']['inside_aoa_count'] + b4_m['aoa_spatial_conformal']['outside_aoa_count']}$, Nested Calibration on Blocks 0--3)}}}} \\\\",
    ])
    _append_conf_panel(b4_m)
    if in_m:
        t4_lines.extend([
            "\\midrule",
            f"\\multicolumn{{8}}{{l}}{{\\textit{{Panel C: Zero-Shot Leave-One-Country-Out Transfer onto India ($n={in_m['aoa_spatial_conformal']['inside_aoa_count'] + in_m['aoa_spatial_conformal']['outside_aoa_count']}$, Calibration Excludes India)}}}} \\\\",
        ])
        _append_conf_panel(in_m)

    b20 = st23["stage3_conformal_spatial_block4"]["alpha_0.2"]["methods"]["aoa_spatial_conformal"]
    b20_raw = st23["stage3_conformal_spatial_block4"]["alpha_0.2"]["methods"]["raw_gaussian_var"]
    all_blk = st23.get("stage3_conformal_all_blocks", {})
    blk_covs = ", ".join(
        f"B{b}={all_blk[f'block_{b}']['methods']['aoa_spatial_conformal']['marginal_coverage']:.3f}"
        for b in range(5)
        if f"block_{b}" in all_blk
    )
    t4_lines.extend([
        "\\midrule",
        f"\\multicolumn{{8}}{{p{{1.02\\textwidth}}}}{{\\footnotesize Per-block $1-\\alpha=0.90$ ESCA coverage: {blk_covs}. Held-out Block 4 at $\\alpha=0.20$: ESCA coverage $= {b20['marginal_coverage']:.4f}$ (width $= {b20['mean_width']:.4f}$, Winkler $= {b20['winkler_score']:.4f}$; Raw GPBoost $= {b20_raw['marginal_coverage']:.4f}$). AURC integrated unnormalized over coverage $\\ge 0.20$.}} \\\\",
        "\\bottomrule",
        "\\end{tabular}%",
        "}",
        "\\end{table*}",
    ])
    p4 = TABLES_DIR / "table_4_conformal.tex"
    p4.write_text("\n".join(t4_lines), encoding="utf-8")
    generated_paths.append(p4)

    # ------------------------------------------------------------------
    # Table 5: Stage 4 Portfolio & External Independent Tree Cohorts (Equal Feature Parity)
    # ------------------------------------------------------------------
    st_map = [
        ("top1_monoculture", "Top-1 Point-Estimate Monoculture"),
        ("equal_weight_mixture", "Equal-Weight Species Mixture"),
        ("point_nsga2_no_conformal", "NSGA-II (Point Estimate Only)"),
        ("esca_conformal_nsga2_wmax45", "ESCA Conformal-LCB NSGA-II ($w_{\\max}=0.45$)"),
    ]
    rows_4 = [st4["strategies"][k] for k, _ in st_map]
    best_4 = _best_dict(
        rows_4,
        [
            ("mean_realized_survival", False),
            ("p10_worst_site_realized_survival", False),
            ("mean_rao_trait_diversity", False),
            ("mean_climate_extreme_stress", True),
            ("mean_point_overoptimism_shortfall", True),
            ("mean_downside_shortfall", True),
        ],
    )

    t5_lines = [
        "\\begin{table*}[t]",
        "\\centering",
        "\\small",
        f"\\caption{{Stage 4 Conformal-LCB NSGA-II Portfolio Performance ($N={st4['n_multispecies_heldout_sites']}$ Multi-Species Sites) and External Individual-Tree Benchmarks Under Equal Feature Parity.}}",
        "\\label{tab:stage4_external}",
        "\\resizebox{\\textwidth}{!}{%",
        "\\begin{tabular}{lcccccc}",
        "\\toprule",
        "\\multicolumn{7}{l}{\\textit{Panel A: Stage 4 Species Portfolio Allocation (All Metrics Computed Uniformly Across Strategies)}} \\\\",
        "Allocation Strategy & Realized $\\uparrow$ & P10 Site $\\uparrow$ & Rao Div. $\\uparrow$ & Stress $\\downarrow$ & Pt. Shortfall $\\downarrow$ & Downside vs. LCB $\\downarrow$ \\\\",
        "\\midrule",
    ]
    for (k, lbl), m in zip(st_map, rows_4):
        disp = f"\\textbf{{{lbl}}}" if k == "esca_conformal_nsga2_wmax45" else lbl
        t5_lines.append(
            f"{disp} & "
            f"{_fmt(m['mean_realized_survival'], best_4['mean_realized_survival'])} & "
            f"{_fmt(m['p10_worst_site_realized_survival'], best_4['p10_worst_site_realized_survival'])} & "
            f"{_fmt(m['mean_rao_trait_diversity'], best_4['mean_rao_trait_diversity'])} & "
            f"{_fmt(m['mean_climate_extreme_stress'], best_4['mean_climate_extreme_stress'])} & "
            f"{_fmt(m['mean_point_overoptimism_shortfall'], best_4['mean_point_overoptimism_shortfall'])} & "
            f"{_fmt(m['mean_downside_shortfall'], best_4['mean_downside_shortfall'])} \\\\"
        )

    w4 = st4.get("wilcoxon_vs_esca", {})
    w_pt = w4.get("point_nsga2_no_conformal", {})
    w_t1 = w4.get("top1_monoculture", {})
    hyg = st4.get("hygiene_audit", {})
    dm = st4.get("duration_matched_subset", {})
    t5_lines.extend([
        "\\midrule",
        f"\\multicolumn{{7}}{{p{{1.02\\textwidth}}}}{{\\footnotesize Strict clean subset ($N={st4['n_multispecies_heldout_sites']}$ sites $\\ge 5$ named taxa with complete TreeGOER stress; dropped {hyg.get('dropped_empty_or_unresolved_species_rows', 0)} unresolved-species rows and {hyg.get('dropped_missing_stress_rows', 0)} missing-stress rows; no zero-stress imputation; {dm.get('n_sites', 0)} duration-matched sites with spread $\\le 0.1$ mo). Downside vs. LCB reports $\\max(0, \\text{{LCB}} - y)$ whereas Pt. Shortfall reports $\\max(0, \\hat{{p}} - y)$. Two-sided Wilcoxon vs. ESCA (Holm-Bonferroni 12-test adj.): vs. Top-1 (Realized $p={w_t1.get('realized_p_two_sided', 1.0):.2e}$, Rao $p={w_t1.get('rao_p_two_sided', 1.0):.2e}$ / adj. ${w_t1.get('rao_p_two_sided_holm_family12', 1.0):.2e}$, Stress $p={w_t1.get('stress_p_two_sided', 1.0):.2e}$, Pt. Shortfall $p={w_t1.get('shortfall_vs_point_p_two_sided', 1.0):.2e}$ / adj. ${w_t1.get('shortfall_vs_point_p_two_sided_holm_family12', 1.0):.2e}$); vs. Point NSGA-II (Realized $p={w_pt.get('realized_p_two_sided', 1.0):.2e}$, Rao $p={w_pt.get('rao_p_two_sided', 1.0):.2e}$, Stress $p={w_pt.get('stress_p_two_sided', 1.0):.2e}$, Pt. Shortfall $p={w_pt.get('shortfall_vs_point_p_two_sided', 1.0):.2e}$).}} \\\\",
        "\\midrule",
        "\\multicolumn{7}{l}{\\textit{Panel B: Within-Cohort Equal-Parity Individual-Tree Survival Benchmarks (Not Zero-Shot Banin Transfer)}} \\\\",
        "Cohort / CV Regime & Model & ROC-AUC $\\uparrow$ & Brier $\\downarrow$ & LogLoss $\\downarrow$ & ECE $\\downarrow$ & Notes \\\\",
        "\\midrule",
    ])

    fi = aux["forestinnov_plot_group_cv"]
    wg = aux["western_ghats_cross_species_12m_cv"]
    ch18 = aux.get("charles_2018_31m_wet_tropics_plot_cv", {})

    ext_blocks = [
        (
            f"ForestInnov (Plot CV, $n={fi['rows']}$, {fi['plots']} plots)",
            fi,
            [
                ("logistic_regression", "Logistic Regression"),
                ("xgboost", "XGBoost"),
                ("lightgbm", "LightGBM"),
                ("esca_gpboost_bernoulli_re", "ESCA-GPBoost (Species RE)"),
            ],
            f"{fi.get('species', 16)} spp, Côte d'Ivoire",
        ),
        (
            f"Western Ghats 12m (Species CV, $n={wg['rows']}$)",
            wg,
            [
                ("logistic_regression", "Logistic Regression (+Plot OHE)"),
                ("xgboost", "XGBoost (+Plot OHE)"),
                ("lightgbm", "LightGBM (+Plot OHE)"),
                ("esca_gpboost_re", "ESCA-GPBoost (Plot+Sp RE)"),
            ],
            f"{wg['species']} spp, India (Anamalai+TreeGOER)",
        ),
    ]
    if ch18:
        ext_blocks.append((
            f"Wet Tropics AU 31m (Plot CV, $n={ch18['rows']}$)",
            ch18,
            [
                ("logistic_regression", "Logistic Regression (+Sp OHE)"),
                ("xgboost", "XGBoost (+Sp OHE)"),
                ("lightgbm", "LightGBM (+Sp OHE)"),
                ("esca_gpboost_bernoulli_re", "ESCA-GPBoost (Plot+Sp RE)"),
            ],
            f"{ch18['species']} CSV codes (abstract: 24), QLD Australia (0 TreeGOER)",
        ))

    ext_specs = [("roc_auc", False), ("brier", True), ("logloss", True), ("ece", True)]
    for cohort_lbl, cdict, mlist, note_txt in ext_blocks:
        avail_e = [(k, ml, cdict[k]) for k, ml in mlist if k in cdict]
        best_e = _best_dict([m for _, _, m in avail_e], ext_specs)
        for idx, (mk, ml, em) in enumerate(avail_e):
            c_col = cohort_lbl if idx == 0 else ""
            n_col = note_txt if idx == 0 else ""
            m_col = f"\\textbf{{{ml}}}" if "esca_gpboost" in mk else ml
            t5_lines.append(
                f"{c_col} & {m_col} & "
                f"{_fmt(em['roc_auc'], best_e['roc_auc'], 4)} & "
                f"{_fmt(em['brier'], best_e['brier'], 5)} & "
                f"{_fmt(em['logloss'], best_e['logloss'], 5)} & "
                f"{_fmt(em['ece'], best_e['ece'], 4)} & {n_col} \\\\"
            )
        if cohort_lbl != ext_blocks[-1][0]:
            t5_lines.append("\\midrule")

    t5_lines.extend([
        "\\midrule",
        f"\\multicolumn{{7}}{{p{{1.02\\textwidth}}}}{{\\footnotesize ForestInnov collinear plot+species RE control yields AUROC $= {fi['esca_gpboost_collinear_plot_re']['roc_auc']:.4f}$ (ECE $= {fi['esca_gpboost_collinear_plot_re']['ece']:.4f}$, mean $\\text{{Var}}(\\text{{plot}}) = {fi['collinear_re_variance']['mean_plot_re_var']:.2f}$, fold-0 $= {fi['collinear_re_variance']['fold0_plot_re_var']:.2f}$ vs. $\\text{{Var}}(\\text{{species}}) = {fi['collinear_re_variance']['mean_species_re_var']:.2f}$).}} \\\\",
        "\\bottomrule", "\\end{tabular}%", "}", "\\end{table*}"
    ])
    p5 = TABLES_DIR / "table_5_portfolio_and_external.tex"
    p5.write_text("\n".join(t5_lines), encoding="utf-8")
    generated_paths.append(p5)

    _mirror_to_manuscript(generated_paths, MANUSCRIPT_TABLES_DIR)
    return [str(p) for p in generated_paths]


def _generate_architecture_diagram() -> list[Path]:
    """Generate clean, non-overlapping ESCA-Restore end-to-end architecture and workflow diagram."""
    fig, ax = plt.subplots(figsize=(12.2, 5.4))
    ax.set_xlim(0.0, 12.2)
    ax.set_ylim(0.0, 5.4)
    ax.axis("off")

    def _box(x: float, y: float, w: float, h: float, title: str, body: str, fc: str, ec: str) -> None:
        patch = FancyBboxPatch(
            (x, y), w, h,
            boxstyle="round,pad=0.06,rounding_size=0.14",
            facecolor=fc, edgecolor=ec, linewidth=1.6, zorder=2,
        )
        ax.add_patch(patch)
        ax.text(x + w / 2, y + h - 0.22, title, ha="center", va="top", fontsize=8.4, fontweight="bold", color=ec, zorder=3)
        ax.text(x + w / 2, y + h / 2 - 0.14, body, ha="center", va="center", fontsize=7.5, color="#1f2933", linespacing=1.28, zorder=3)

    def _arrow(x1: float, y1: float, x2: float, y2: float) -> None:
        ax.annotate(
            "", xy=(x2, y2), xytext=(x1, y1),
            arrowprops=dict(arrowstyle="-|>,head_width=0.22,head_length=0.45", lw=1.5, color="#334e68"),
            zorder=4,
        )

    # Top row: Data Streams -> Stage 0 -> Stage 1 -> Stage 2
    _box(
        0.25, 3.05, 2.55, 1.90,
        "Public EO & Field Inputs",
        "OSM Vectors & City Boxes\n10m ESA WorldCover & 30m JRC\nCopernicus GLO-30 DEM\nSoilGrids v2.0 (Mean + IQR90)\nCHELSA v2.1 + NASA POWER\nTreeGOER + Field Censuses",
        "#f0f4f8", "#102a43",
    )
    _box(
        3.25, 3.05, 2.65, 1.90,
        "Stage 0: Evidential DST",
        "3-Ch Prior + Live EO BPAs\n(OSM, Soil Uncert., Climate/DEM)\nDempster Conflict $K_{\\mathrm{tot}}$ & $m(\\Omega)$\nGate: PLANTABLE,\nAUDIT_CONFLICT, or BLOCKED",
        "#e6f4ea", "#137333",
    )
    _box(
        6.35, 3.05, 2.65, 1.90,
        "Stage 1: Niche & Physics",
        "TreeGOER Taxonomic Lookup\n(752/907 Binomials; $Q_{05}$–$Q_{95}$)\nStd. Median-IQR $z$-Margins\nMax Climate Tail Exceedance\nFAO-56 AI, CMI, Horn, TRI, TPI",
        "#e8f0fe", "#1a73e8",
    )
    _box(
        9.45, 3.05, 2.50, 1.90,
        "Stage 2: Survival GPBoost",
        "Empirical Profile Beta-Binomial\n($w \\leq 25$ Matched Trial Caps)\nMonotone Niche-Tail Boosting\nCrossed Study + Species RE\nOutputs Mean $\\hat{\\mu}$ & Std $\\hat{s}$",
        "#fef7e0", "#b06000",
    )

    _arrow(2.86, 4.00, 3.19, 4.00)
    _arrow(5.96, 4.00, 6.29, 4.00)
    _arrow(9.06, 4.00, 9.39, 4.00)

    # Bottom row (Right to Left or clean Left-to-Right connected down cleanly)
    _box(
        0.25, 0.72, 3.55, 1.75,
        "Stage 3: AOA + Conformal Gate",
        "Site-Replicate-Masked TreeSHAP DI\nCross-Block Leak-Isolated Cal. OOF\nNested-CV Shrunk Multiplier ($\\gamma, \\beta$)\nThree-Way Deferral Gate:\nRECOMMEND / DEFER_FIELD_AUDIT / UNSUITABLE",
        "#fce8e6", "#c5221f",
    )
    _box(
        4.25, 0.72, 3.65, 1.75,
        "Stage 4: Conformal-LCB NSGA-II",
        "Capped-Simplex Pareto Front ($w_{\\max}=0.45$)\nMax Conformal LCB Survival $L^{(0.90)}$\nMax Rao Functional Trait Diversity\nMin Extreme P90/P10 Climate Stress\nNormalized Utopia Knee Portfolio",
        "#f3e8fd", "#7627bb",
    )
    _box(
        8.35, 0.72, 3.60, 1.75,
        "Fail-Closed Operational Stack",
        "5x SHA-256 Verified Flask Runtime\nHTTP 503 Tamper / Missing Guard\nSpring Boot Hard Physical Vetoes\nDefault Approved=False Publication Gate\nReact Dual Conformal vs. Rule-Only UI",
        "#e0f2fe", "#075985",
    )

    # Down-right connector from Stage 2 down to Stage 3
    ax.plot([10.70, 10.70, 2.02, 2.02], [2.98, 2.72, 2.72, 2.55], color="#334e68", lw=1.5, zorder=1)
    _arrow(2.02, 2.66, 2.02, 2.53)
    _arrow(3.86, 1.60, 4.19, 1.60)
    _arrow(7.96, 1.60, 8.29, 1.60)

    # External legend key cleanly below the flow boxes
    legend_handles = [
        FancyBboxPatch((0, 0), 1, 1, boxstyle="round", facecolor="#f0f4f8", edgecolor="#102a43", label="Public Inputs"),
        FancyBboxPatch((0, 0), 1, 1, boxstyle="round", facecolor="#e6f4ea", edgecolor="#137333", label="Stage 0 DST"),
        FancyBboxPatch((0, 0), 1, 1, boxstyle="round", facecolor="#e8f0fe", edgecolor="#1a73e8", label="Stage 1 Physics"),
        FancyBboxPatch((0, 0), 1, 1, boxstyle="round", facecolor="#fef7e0", edgecolor="#b06000", label="Stage 2 Survival"),
        FancyBboxPatch((0, 0), 1, 1, boxstyle="round", facecolor="#fce8e6", edgecolor="#c5221f", label="Stage 3 UQ Gate"),
        FancyBboxPatch((0, 0), 1, 1, boxstyle="round", facecolor="#f3e8fd", edgecolor="#7627bb", label="Stage 4 NSGA-II"),
        FancyBboxPatch((0, 0), 1, 1, boxstyle="round", facecolor="#e0f2fe", edgecolor="#075985", label="Runtime Stack"),
    ]
    ax.legend(
        handles=legend_handles,
        loc="upper center",
        bbox_to_anchor=(0.5, 0.08),
        ncol=7,
        frameon=False,
        fontsize=7.6,
        handlelength=1.4,
        columnspacing=1.0,
    )
    ax.text(6.1, 5.22, "ESCA-Restore End-to-End Scientific Calibration & Verification Architecture", ha="center", va="center", fontsize=11.0, fontweight="bold", color="#102a43")

    out_paths: list[Path] = []
    for ext in ("svg", "png"):
        out0 = FIGURES_DIR / f"fig0_esca_architecture.{ext}"
        fig.savefig(out0, dpi=300, bbox_inches="tight", pad_inches=0.12)
        out_paths.append(out0)
    plt.close(fig)
    return out_paths


def generate_figures() -> list[str]:
    """Generate clean publication-grade vector SVG and high-DPI PNG figures directly from observed outputs."""
    ensure_directories()
    FIGURES_DIR.mkdir(parents=True, exist_ok=True)
    MANUSCRIPT_FIGURES_DIR.mkdir(parents=True, exist_ok=True)
    plt.rcParams.update({"font.size": 10, "axes.spines.top": False, "axes.spines.right": False})
    saved_paths: list[Path] = _generate_architecture_diagram()

    st23 = json.loads((ARTIFACTS_DIR / "stage2_3_banin_results.json").read_text(encoding="utf-8"))
    st4 = json.loads((ARTIFACTS_DIR / "stage4_portfolio_results.json").read_text(encoding="utf-8"))
    oof0 = pd.read_parquet(ARTIFACTS_DIR / "stage0_oof_predictions.parquet")
    oof2 = pd.read_parquet(ARTIFACTS_DIR / "banin_oof_predictions.parquet")

    # ------------------------------------------------------------------
    # Figure 1: Empirical Semivariogram & Multi-Regime wBrier Comparison
    # ------------------------------------------------------------------
    fig, axes = plt.subplots(1, 2, figsize=(11.6, 5.0))
    sv_fine = st23.get("semivariogram_fine_km")
    sv = st23["semivariogram"]
    if sv_fine:
        axes[0].plot(sv_fine.get("midpoints_km") or sv_fine["lags_km"], sv_fine["semivariance"], "o-", color="#1b4965", lw=2, label="Empirical semivariance (fine bins)")
        axes[0].set_xscale("log")
        axes[0].axhline(sv_fine["sill_variance"], color="#d95f02", ls="--", lw=1.5, label=f"Sill var ({sv_fine['sill_variance']:.4f})")
        axes[0].axvline(17.5, color="#1b9e77", ls=":", lw=1.8, label="Range crossover (~10–25 km)")
        axes[0].set_xlabel("Great-Circle Haversine Distance Lag (km, log scale)")
        axes[0].set_xticks([5, 17.5, 37.5, 75, 150, 350, 750, 1500])
        axes[0].set_xticklabels(["5", "18", "38", "75", "150", "350", "750", "1500"], fontsize=7.8)
    else:
        axes[0].plot(sv["lags_km"], sv["semivariance"], "o-", color="#1b4965", lw=2, label="Empirical semivariance")
        axes[0].axhline(sv["sill_variance"], color="#d95f02", ls="--", lw=1.5, label=f"Sill var ({sv['sill_variance']:.4f})")
        axes[0].axvline(sv["practical_range_km"], color="#1b9e77", ls=":", lw=1.8, label=f"First-lag bin ({sv['practical_range_km']:.0f} km)")
        axes[0].set_xlabel("Great-Circle Haversine Distance Lag (km)")
    axes[0].set_ylabel("Empirical Semivariance $\\hat{\\gamma}(h)$")
    axes[0].set_title("A. Spatial Autocorrelation Across 112 Sites", pad=10)
    axes[0].legend(frameon=False, fontsize=8.3, loc="upper center", bbox_to_anchor=(0.5, -0.20), ncol=2)

    regimes = ["Random CV\n(Leakage Ctrl)", "Spatial Block\nCV", "Study-Group\nCV", "LOCO\n(Country)"]
    gpb_scores = [
        st23["naive_random_cv_leakage_control"]["models"]["esca_gpboost_betabinomial"]["weighted_brier"],
        st23["spatial_block_cv"]["models"]["esca_gpboost_betabinomial"]["weighted_brier"],
        st23["study_group_cv"]["models"]["esca_gpboost_betabinomial"]["weighted_brier"],
        st23["loco_country_cv"]["models"]["esca_gpboost_betabinomial"]["weighted_brier"],
    ]
    lgb_scores = [
        st23["naive_random_cv_leakage_control"]["models"]["lightgbm_flat"]["weighted_brier"],
        st23["spatial_block_cv"]["models"]["lightgbm_flat"]["weighted_brier"],
        st23["study_group_cv"]["models"]["lightgbm_flat"]["weighted_brier"],
        st23["loco_country_cv"]["models"]["lightgbm_flat"]["weighted_brier"],
    ]
    x = np.arange(len(regimes))
    w = 0.36
    b1 = axes[1].bar(x - w / 2, lgb_scores, width=w, color="#8da0cb", label=r"LightGBM (Flat, $w \leq 25$)")
    b2 = axes[1].bar(x + w / 2, gpb_scores, width=w, color="#1b4965", label="ESCA-GPBoost Beta-Binomial")
    for bars in (b1, b2):
        for bar in bars:
            h = bar.get_height()
            axes[1].text(bar.get_x() + bar.get_width() / 2, h + 0.0018, f"{h:.4f}", ha="center", va="bottom", fontsize=7.6)
    axes[1].set_xticks(x)
    axes[1].set_xticklabels(regimes, fontsize=8.8)
    axes[1].set_ylabel("Weighted Brier Score $\\downarrow$")
    axes[1].set_ylim(0.0, max(max(lgb_scores), max(gpb_scores)) * 1.18)
    axes[1].set_title("B. Spatial Optimism Leakage & Model Generalization", pad=10)
    axes[1].legend(frameon=False, fontsize=8.3, loc="upper center", bbox_to_anchor=(0.5, -0.20), ncol=2)
    fig.tight_layout()
    fig.subplots_adjust(bottom=0.25)
    for ext in ("svg", "png"):
        out1 = FIGURES_DIR / f"fig1_spatial_variogram_and_cv.{ext}"
        fig.savefig(out1, dpi=300, bbox_inches="tight", pad_inches=0.14)
        saved_paths.append(out1)
    plt.close(fig)

    # ------------------------------------------------------------------
    # Figure 2: Stage 0 Total Uncertainty (K + (1-K)Theta) + Risk-Coverage
    # ------------------------------------------------------------------
    fig, axes = plt.subplots(1, 2, figsize=(11.6, 5.0))
    comp = oof0[oof0["osm_eo_disagreement"] != -1].copy()
    comp["total_ci"] = comp["dst_conflict_k"] + (1.0 - comp["dst_conflict_k"]) * comp["dst_vacuity_u"]
    agree_k = comp.loc[comp["osm_eo_disagreement"] == 0, "dst_conflict_k"].to_numpy()
    dis_k = comp.loc[comp["osm_eo_disagreement"] == 1, "dst_conflict_k"].to_numpy()
    agree_ci = comp.loc[comp["osm_eo_disagreement"] == 0, "total_ci"].to_numpy()
    dis_ci = comp.loc[comp["osm_eo_disagreement"] == 1, "total_ci"].to_numpy()

    bp = axes[0].boxplot(
        [agree_k, dis_k, agree_ci, dis_ci],
        tick_labels=[
            "Agree\n($K_{\\mathrm{tot}}$ Only)",
            "Disagree\n($K_{\\mathrm{tot}}$ Only)",
            "Agree\n(Total Unc.)",
            "Disagree\n(Total Unc.)",
        ],
        patch_artist=True,
        showfliers=False,
    )
    for patch, color in zip(bp["boxes"], ["#b3cde3", "#fdcdac", "#66c2a5", "#fc8d62"]):
        patch.set_facecolor(color)
        patch.set_alpha(0.85)
    axes[0].set_ylabel("Dempster-Shafer Uncertainty Score")
    axes[0].set_title("A. 4-Ch Conflict $K_{\\mathrm{tot}}$ vs. Total (Outliers Hidden)", pad=10)
    axes[0].legend(
        handles=bp["boxes"][:4],
        labels=[
            "Agree ($K_{\\mathrm{tot}}$)",
            "Disagree ($K_{\\mathrm{tot}}$)",
            "Agree ($K_{\\mathrm{tot}}+(1-K_{\\mathrm{tot}})m(\\Omega)$)",
            "Disagree ($K_{\\mathrm{tot}}+(1-K_{\\mathrm{tot}})m(\\Omega)$)",
        ],
        frameon=False, fontsize=7.6, loc="upper center", bbox_to_anchor=(0.5, -0.20), ncol=2,
    )

    y = oof2["survival_prop"].to_numpy()
    p = oof2["pred_esca_gpboost_betabinomial"].to_numpy()
    esca_width = (oof2["conformal90_upper"] - oof2["conformal90_lower"]).to_numpy()
    std_raw = oof2["gpboost_bb_std"].to_numpy()
    z90 = float(norm.ppf(0.95))
    raw_width = (
        oof2["conf90_width_raw_gaussian_var"].to_numpy()
        if "conf90_width_raw_gaussian_var" in oof2.columns
        else np.clip(p + z90 * std_raw, 0.0, 1.0) - np.clip(p - z90 * std_raw, 0.0, 1.0)
    )
    curve_specs = [
        ("ESCA AOA-Conformal (Proposed)", esca_width, "#1b4965", "-"),
        ("Raw GPBoost Variance Band", raw_width, "#d95f02", "--"),
    ]
    if "conf90_width_split_conformal" in oof2.columns:
        curve_specs.append(("Split Conformal (MAPIE-style)", oof2["conf90_width_split_conformal"].to_numpy(), "#7570b3", ":"))
    if "conf90_width_gpvar_conformal" in oof2.columns:
        curve_specs.append(("GP-Variance Conformal", oof2["conf90_width_gpvar_conformal"].to_numpy(), "#1b9e77", "-."))
    for name, score, color, ls in curve_specs:
        ord_idx = np.argsort(score)
        se_ord = (y[ord_idx] - p[ord_idx]) ** 2
        covs = np.arange(1, len(se_ord) + 1) / len(se_ord)
        cum_risk = np.cumsum(se_ord) / np.arange(1, len(se_ord) + 1)
        m = covs >= 0.20
        aurc_val = float(np.trapezoid(cum_risk[m], covs[m]))
        axes[1].plot(covs[m], cum_risk[m], ls=ls, color=color, lw=1.9, label=f"{name} ($\\mathrm{{AURC}}_{{[0.2,1]}}={aurc_val:.5f}$)")
    axes[1].set_xlabel(r"Selective Coverage Fraction (Accepted Cohorts, $\geq 0.20$)")
    axes[1].set_ylabel("Selective Mean Squared Error $\\downarrow$")
    axes[1].set_title("B. Pooled 5-Fold Leak-Isolated Risk-Coverage Curve", pad=10)
    axes[1].legend(frameon=False, fontsize=7.6, loc="upper center", bbox_to_anchor=(0.5, -0.20), ncol=1)
    fig.tight_layout()
    fig.subplots_adjust(bottom=0.25)
    for ext in ("svg", "png"):
        out2 = FIGURES_DIR / f"fig2_dst_conflict_and_risk_coverage.{ext}"
        fig.savefig(out2, dpi=300, bbox_inches="tight", pad_inches=0.14)
        saved_paths.append(out2)
    plt.close(fig)

    # ------------------------------------------------------------------
    # Figure 3: Stage 4 Multi-Objective Portfolio Comparison (3 Separate-Scale Panels)
    # ------------------------------------------------------------------
    fig, axes = plt.subplots(1, 3, figsize=(13.8, 4.9))
    strat_specs = [
        ("top1_monoculture", "Top-1\nMono.", "#d95f02", "X", (16, -2)),
        ("equal_weight_mixture", "Equal-\nWeight", "#7570b3", "s", (-64, -28)),
        ("point_nsga2_no_conformal", "Point\nNSGA-II", "#e7298a", "^", (-74, 16)),
        ("esca_conformal_nsga2_wmax45", "ESCA\nConf.-LCB", "#1b4965", "o", (-112, 2)),
    ]
    xs_pt, ys_pt = [], []
    for key, label, color, marker, offset in strat_specs:
        m = st4["strategies"][key]
        xv, yv = m["mean_rao_trait_diversity"], m["mean_realized_survival"]
        xs_pt.append(xv)
        ys_pt.append(yv)
        axes[0].scatter(xv, yv, s=110, color=color, marker=marker, zorder=4, label=label.replace("\n", " "))
        axes[0].annotate(
            label.replace("\n", " "),
            (xv, yv),
            xytext=offset,
            textcoords="offset points",
            fontsize=7.7,
            fontweight="bold" if key == "esca_conformal_nsga2_wmax45" else "normal",
            arrowprops=dict(arrowstyle="-", color="#627d98", lw=0.8),
        )
    axes[0].set_xlim(-0.05, max(xs_pt) + 0.08)
    axes[0].set_ylim(min(ys_pt) - 0.0055, max(ys_pt) + 0.0055)
    axes[0].set_ylim(min(ys_pt) - 0.006, max(ys_pt) + 0.006)
    axes[0].set_xlabel("Rao Functional-Trait Complementarity $\\uparrow$")
    axes[0].set_ylabel("Mean Realized Survival $\\uparrow$")
    axes[0].set_title(f"A. Diversity vs. Survival ($N={st4['n_multispecies_heldout_sites']}$)", pad=10)
    axes[0].legend(frameon=False, fontsize=7.6, loc="upper center", bbox_to_anchor=(0.5, -0.22), ncol=2)

    skeys = [s[0] for s in strat_specs]
    slabels = [s[1] for s in strat_specs]
    p10_vals = [st4["strategies"][k]["p10_worst_site_realized_survival"] for k in skeys]
    short_vals = [st4["strategies"][k]["mean_point_overoptimism_shortfall"] for k in skeys]
    stress_vals = [st4["strategies"][k]["mean_climate_extreme_stress"] for k in skeys]
    bx = np.arange(len(skeys))
    bw = 0.34
    rb1 = axes[1].bar(bx - bw / 2, p10_vals, width=bw, color="#1b9e77", label="P10 Worst-Site Surv. $\\uparrow$")
    rb2 = axes[1].bar(bx + bw / 2, short_vals, width=bw, color="#7570b3", label="Pt. Over-Opt. Shortfall $\\downarrow$")
    for bars in (rb1, rb2):
        for bar in bars:
            h = bar.get_height()
            lbl_3 = str(Decimal(str(h)).quantize(Decimal("0.001"), rounding=ROUND_HALF_UP))
            axes[1].text(bar.get_x() + bar.get_width() / 2, h + 0.008, lbl_3, ha="center", va="bottom", fontsize=7.2)
    axes[1].set_xticks(bx)
    axes[1].set_xticklabels(slabels, fontsize=8.1)
    axes[1].set_ylabel("Probability Scale [0, 1]")
    axes[1].set_ylim(0.0, max(max(p10_vals), max(short_vals)) * 1.24)
    axes[1].set_title("B. P10 Survival & Shortfall (Prob. Scale)", pad=10)
    axes[1].legend(frameon=False, fontsize=7.6, loc="upper center", bbox_to_anchor=(0.5, -0.22), ncol=1)

    rb3 = axes[2].bar(bx, stress_vals, width=0.50, color=["#d95f02", "#7570b3", "#e7298a", "#1b4965"])
    for bar in rb3:
        h = bar.get_height()
        lbl_3 = str(Decimal(str(h)).quantize(Decimal("0.001"), rounding=ROUND_HALF_UP))
        axes[2].text(bar.get_x() + bar.get_width() / 2, h + 0.04, lbl_3, ha="center", va="bottom", fontsize=7.4)
    axes[2].set_xticks(bx)
    axes[2].set_xticklabels(slabels, fontsize=8.1)
    axes[2].set_ylabel("Mean Climate-Extreme Stress Units $\\downarrow$")
    axes[2].set_ylim(0.0, max(stress_vals) * 1.20)
    axes[2].set_title("C. Extreme Climate Tail Risk (Stress Units)", pad=10)
    fig.tight_layout()
    fig.subplots_adjust(bottom=0.27)
    for ext in ("svg", "png"):
        out3 = FIGURES_DIR / f"fig3_portfolio_tradeoff.{ext}"
        fig.savefig(out3, dpi=300, bbox_inches="tight", pad_inches=0.14)
        saved_paths.append(out3)
    plt.close(fig)

    # ------------------------------------------------------------------
    # Figure 4: TreeSHAP Top-15 Feature Importance & Stage 3 Alpha Frontier
    # ------------------------------------------------------------------
    shap_top = st23.get("treeshap_feature_importance", [])[:15]
    alpha_f = st23.get("stage3_alpha_frontier_pooled", {})
    if shap_top and alpha_f:
        fig, axes = plt.subplots(1, 2, figsize=(12.6, 5.2))
        feat_names_plot = [r["feature"] for r in reversed(shap_top)]
        feat_means = [r["mean_norm_abs_shap"] for r in reversed(shap_top)]
        feat_stds = [r["std_norm_abs_shap"] for r in reversed(shap_top)]
        y_pos = np.arange(len(feat_names_plot))
        axes[0].barh(y_pos, feat_means, xerr=feat_stds, color="#1b4965", alpha=0.88, capsize=2.5)
        axes[0].set_yticks(y_pos)
        axes[0].set_yticklabels(feat_names_plot, fontsize=7.8)
        axes[0].set_xlabel(r"Mean Normalized $|{\mathrm{SHAP}}|$ Importance (5 Spatial Folds)")
        axes[0].set_title("A. Top-15 TreeSHAP Predictors (AOA Weights)", pad=10)

        a_keys = sorted(alpha_f.keys(), key=lambda k: float(k))
        alphas = [float(alpha_f[k]["alpha"]) for k in a_keys]
        targets = [1.0 - a for a in alphas]
        esca_cov = [alpha_f[k]["aoa_spatial_conformal"]["marginal_coverage"] for k in a_keys]
        raw_cov = [alpha_f[k]["raw_gaussian_var"]["marginal_coverage"] for k in a_keys]
        esca_defer = [alpha_f[k]["aoa_spatial_conformal"]["three_way_defer_pct"] for k in a_keys]
        esca_rec = [alpha_f[k]["aoa_spatial_conformal"]["three_way_recommend_pct"] for k in a_keys]
        esca_exc = [alpha_f[k]["aoa_spatial_conformal"]["three_way_exclude_pct"] for k in a_keys]

        ax_r = axes[1].twinx()
        ax_r.spines["top"].set_visible(False)
        l1 = axes[1].plot(alphas, targets, "k--", lw=1.2, label=r"Target $1-\alpha$")
        l2 = axes[1].plot(alphas, esca_cov, "o-", color="#1b4965", lw=2.0, label="ESCA Coverage")
        l3 = axes[1].plot(alphas, raw_cov, "s:", color="#d95f02", lw=1.7, label="Raw GPBoost Coverage")
        l4 = ax_r.plot(alphas, esca_defer, "^-.", color="#7570b3", lw=1.8, label="Defer % (right axis)")
        l5 = ax_r.plot(alphas, esca_rec, "v--", color="#1b9e77", lw=1.4, label="Recommend % (right)")
        l6 = ax_r.plot(alphas, esca_exc, "d:", color="#e7298a", lw=1.4, label="Exclude % (right)")

        axes[1].set_xlabel(r"Conformal Miscoverage Level $\alpha$")
        axes[1].set_ylabel("Empirical / Target Coverage")
        axes[1].set_ylim(0.25, 1.02)
        ax_r.set_ylabel("Three-Way Decision Share (%)")
        ax_r.set_ylim(0.0, 105.0)
        axes[1].set_xticks(alphas)
        axes[1].set_title(r"B. Risk-Level Frontier ($\alpha \in [0.10, 0.30]$, Pooled $N=3,377$)", pad=10)
        lines = l1 + l2 + l3 + l4 + l5 + l6
        labels = [ln.get_label() for ln in lines]
        axes[1].legend(lines, labels, frameon=False, fontsize=7.5, loc="upper center", bbox_to_anchor=(0.5, -0.18), ncol=3)
        fig.tight_layout()
        fig.subplots_adjust(bottom=0.25)
        for ext in ("svg", "png"):
            out4 = FIGURES_DIR / f"fig4_treeshap_and_alpha_frontier.{ext}"
            fig.savefig(out4, dpi=300, bbox_inches="tight", pad_inches=0.14)
            saved_paths.append(out4)
        plt.close(fig)

    _mirror_to_manuscript(saved_paths, MANUSCRIPT_FIGURES_DIR)
    return [str(p) for p in saved_paths]


def _rel_manifest_path(p: str | Path) -> str:
    pp = Path(p).resolve()
    for base in (PROJECT_ROOT.resolve(), ARTIFACTS_DIR.resolve()):
        try:
            return str(pp.relative_to(base)).replace("\\", "/")
        except ValueError:
            continue
    return pp.name


def generate_all() -> dict[str, Any]:
    tables = generate_latex_tables()
    figures = generate_figures()
    manifest = {
        "tables": [_rel_manifest_path(p) for p in tables],
        "figures": [_rel_manifest_path(p) for p in figures],
    }
    (ARTIFACTS_DIR / "publication_artifacts_manifest.json").write_text(json.dumps(manifest, indent=2), encoding="utf-8")
    return manifest


if __name__ == "__main__":
    print(json.dumps(generate_all(), indent=2))
