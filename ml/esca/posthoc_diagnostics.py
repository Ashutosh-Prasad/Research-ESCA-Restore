"""Reproducible post-hoc hierarchical variance decomposition and Mondrian conformal bootstrap audit.

Reads strictly from ml/artifacts/esca/banin_oof_predictions.parquet and writes
ml/artifacts/esca/posthoc_diagnostics.json with zero modifications to core Stage 0-4 outputs.
"""

from __future__ import annotations

import json
import math
from decimal import Decimal
from pathlib import Path
from typing import Any

import numpy as np
import pandas as pd
from scipy import sparse
from scipy.sparse.linalg import lsqr

from ml.esca.config import ARTIFACTS_DIR, PRIMARY_SEED, write_json

OOF_PATH: Path = ARTIFACTS_DIR / "banin_oof_predictions.parquet"
OUT_PATH: Path = ARTIFACTS_DIR / "posthoc_diagnostics.json"


def _conformal_quantile(scores: np.ndarray, alpha: float) -> float:
    arr = np.sort(np.asarray(scores, dtype=float))
    n = len(arr)
    k = math.ceil(Decimal(n + 1) * (Decimal("1") - Decimal(str(alpha))))
    return float("inf") if k > n else float(arr[max(0, k - 1)])


def _ols_residual_variance(df: pd.DataFrame, y: np.ndarray, log_dur_z: np.ndarray, cols: list[str]) -> dict[str, float]:
    mats = []
    for col in cols:
        if col == "_log_dur":
            mats.append(sparse.csc_matrix(log_dur_z[:, None]))
        else:
            codes = pd.Categorical(df[col]).codes
            mats.append(
                sparse.csc_matrix(
                    (np.ones(len(df)), (np.arange(len(df)), codes)),
                    shape=(len(df), int(codes.max()) + 1),
                )
            )
    x_mat = sparse.hstack(mats).tocsc()
    y_c = y - y.mean()
    coef = lsqr(x_mat, y_c)[0]
    rss = float(np.sum((y_c - x_mat @ coef) ** 2))
    n = len(y)
    rank = int(np.linalg.matrix_rank(x_mat.toarray()))
    df_resid = max(1, n - rank)
    tot_var = float(np.var(y, ddof=1))
    resid_var_adj = rss / df_resid
    resid_var_ddof1 = float(np.var(y_c - x_mat @ coef, ddof=1))
    return {
        "n_params_cols": int(x_mat.shape[1]),
        "matrix_rank": rank,
        "df_resid": df_resid,
        "residual_variance": round(resid_var_adj, 5),
        "remaining_pct": round((resid_var_adj / tot_var) * 100.0, 2),
        "adjusted_r2": round(1.0 - resid_var_adj / tot_var, 4),
        "unadjusted_ddof1_residual_variance": round(resid_var_ddof1, 5),
        "unadjusted_ddof1_remaining_pct": round((resid_var_ddof1 / tot_var) * 100.0, 2),
        "in_sample_r2": round(1.0 - resid_var_ddof1 / tot_var, 4),
    }


def _eval_onesided_bootstrap(
    y: np.ndarray,
    p: np.ndarray,
    blk: np.ndarray,
    aoa: np.ndarray,
    dur: np.ndarray,
    sites: np.ndarray,
    alpha: float,
    mondrian_dur: bool,
    n_boot: int = 2000,
    seed: int = PRIMARY_SEED,
) -> dict[str, Any]:
    lo = np.zeros_like(y)
    dur_bin = np.where(dur <= 12.0, 0, np.where(dur <= 36.0, 1, 2))
    y_bin = (y >= 0.50).astype(float)
    overall_br = float(y_bin.mean())
    bin_br = np.array([float(y_bin[dur_bin == g].mean()) for g in (0, 1, 2)])

    for b_id in sorted(np.unique(blk)):
        if mondrian_dur:
            for g_id in (0, 1, 2):
                tr = (blk != b_id) & (dur_bin == g_id)
                te = (blk == b_id) & (dur_bin == g_id)
                if te.sum() == 0:
                    continue
                q_v = _conformal_quantile(p[tr] - y[tr], alpha)
                lo[te] = np.clip(p[te] - q_v, 0.0, 1.0)
        else:
            tr = blk != b_id
            te = blk == b_id
            q_v = _conformal_quantile(p[tr] - y[tr], alpha)
            lo[te] = np.clip(p[te] - q_v, 0.0, 1.0)

    rec = aoa & (lo >= 0.50)
    prec = float(y_bin[rec].mean()) if rec.any() else None
    hm_br = float(bin_br[dur_bin[rec]].mean()) if rec.any() else None

    rng = np.random.default_rng(seed)
    uniq_sites = np.unique(sites)
    s_idx = [np.where(sites == s)[0] for s in uniq_sites]
    n_s = len(uniq_sites)
    s_rn = np.array([rec[ix].sum() for ix in s_idx], float)
    s_rh = np.array([(y_bin[ix] * rec[ix]).sum() for ix in s_idx], float)
    s_tn = np.array([len(ix) for ix in s_idx], float)
    s_th = np.array([y_bin[ix].sum() for ix in s_idx], float)
    s_hm = np.array([(bin_br[dur_bin[ix]] * rec[ix]).sum() for ix in s_idx], float)

    l_ov: list[float] = []
    l_hm: list[float] = []
    for _ in range(n_boot):
        draw = rng.integers(0, n_s, size=n_s)
        rn = s_rn[draw].sum()
        if rn <= 0:
            continue
        pr_b = s_rh[draw].sum() / rn
        l_ov.append(float(pr_b - s_th[draw].sum() / s_tn[draw].sum()))
        l_hm.append(float(pr_b - s_hm[draw].sum() / rn))

    ov_ci = np.percentile(l_ov, [2.5, 97.5])
    hm_ci = np.percentile(l_hm, [2.5, 97.5])
    ov_arr = np.asarray(l_ov)
    hm_arr = np.asarray(l_hm)
    ov_p = float(2.0 * min(np.mean(ov_arr <= 0), np.mean(ov_arr >= 0)))
    hm_p = float(2.0 * min(np.mean(hm_arr <= 0), np.mean(hm_arr >= 0)))

    return {
        "alpha": alpha,
        "mondrian_duration": mondrian_dur,
        "empirical_coverage": round(float((y >= lo).mean()), 4),
        "mean_lower_bound": round(float(lo.mean()), 4),
        "recommend_count": int(rec.sum()),
        "recommend_pct": round(float(rec.mean() * 100.0), 2),
        "precision": round(prec, 4) if prec is not None else None,
        "overall_lift_pp": round((prec - overall_br) * 100.0, 2) if prec is not None else None,
        "overall_lift_ci95_pp": [round(float(ov_ci[0] * 100.0), 2), round(float(ov_ci[1] * 100.0), 2)],
        "overall_lift_p_two_sided": round(ov_p, 4),
        "horizon_matched_base_rate": round(hm_br, 4) if hm_br is not None else None,
        "horizon_matched_lift_pp": round((prec - hm_br) * 100.0, 2) if (prec is not None and hm_br is not None) else None,
        "horizon_matched_lift_ci95_pp": [round(float(hm_ci[0] * 100.0), 2), round(float(hm_ci[1] * 100.0), 2)],
        "horizon_matched_lift_p_two_sided": round(hm_p, 4),
        "horizon_coverage_pct": {
            "le_12m": round(float((y[dur_bin == 0] >= lo[dur_bin == 0]).mean() * 100.0), 2),
            "12_to_36m": round(float((y[dur_bin == 1] >= lo[dur_bin == 1]).mean() * 100.0), 2),
            "gt_36m": round(float((y[dur_bin == 2] >= lo[dur_bin == 2]).mean() * 100.0), 2),
        },
    }


def run_posthoc_diagnostics(oof_path: Path = OOF_PATH, out_path: Path = OUT_PATH) -> dict[str, Any]:
    df = pd.read_parquet(oof_path)
    y = df["survival_prop"].to_numpy(dtype=float)
    p = df["pred_esca_gpboost_betabinomial"].to_numpy(dtype=float)
    blk = df["spatial_block"].to_numpy()
    aoa = df["inside_aoa"].to_numpy(dtype=bool)
    dur = df["duration_months"].to_numpy(dtype=float)
    sites = df["site_key"].to_numpy()

    tot_var = float(np.var(y, ddof=1))
    log_dur_z = np.log1p(dur)
    log_dur_z = (log_dur_z - log_dur_z.mean()) / log_dur_z.std()

    cell_sz = df.groupby(["site_key", "species_canonical", "duration_months"]).size()
    rep_idx = cell_sz[cell_sz >= 2].index
    rep_df = df.set_index(["site_key", "species_canonical", "duration_months"]).loc[rep_idx]
    r_cell = rep_df["survival_prop"] - rep_df.groupby(level=[0, 1, 2])["survival_prop"].transform("mean")
    var_cell = float((r_cell ** 2).sum() / (len(rep_df) - len(rep_idx)))

    # Empty-species sensitivity (82 unresolved rows share "" in species_canonical)
    empty_mask = df["species_canonical"].astype(str).str.strip() == ""
    df_disagg = df.copy()
    df_disagg["_species_disagg"] = df["species_canonical"].astype(str)
    df_disagg.loc[empty_mask, "_species_disagg"] = [f"__EMPTY_{i}" for i in range(int(empty_mask.sum()))]
    rep_empty_idx = [ix for ix in rep_idx if str(ix[1]).strip() == ""]
    rep_nonempty_idx = [ix for ix in rep_idx if str(ix[1]).strip() != ""]
    rep_ne_df = df.set_index(["site_key", "species_canonical", "duration_months"]).loc[rep_nonempty_idx]
    r_cell_ne = rep_ne_df["survival_prop"] - rep_ne_df.groupby(level=[0, 1, 2])["survival_prop"].transform("mean")
    var_cell_ne = float((r_cell_ne ** 2).sum() / (len(rep_ne_df) - len(rep_nonempty_idx)))
    n_empty_rep_rows = int(sum(int(cell_sz.loc[ix]) for ix in rep_empty_idx))

    dur_bin = np.where(dur <= 12.0, 0, np.where(dur <= 36.0, 1, 2))
    y_bin = (y >= 0.50).astype(float)
    top_dec_thr = float(np.quantile(p, 0.90))
    top_dec_p10 = float(np.quantile(y[p >= top_dec_thr], 0.10))

    payload: dict[str, Any] = {
        "source_oof_parquet": "ml/artifacts/esca/banin_oof_predictions.parquet",
        "n_rows": int(len(df)),
        "n_sites": int(df["site_key"].nunique()),
        "n_species_canonical_keys": int(df["species_canonical"].nunique()),
        "n_species_canonical_keys_note": "504 named binomials + 1 pooled empty-string key covering 82 unresolved-species rows.",
        "total_variance_survival_prop": round(tot_var, 5),
        "base_rate_ge_050": {
            "overall_pct": round(float(y_bin.mean() * 100.0), 2),
            "le_12m_pct": round(float(y_bin[dur_bin == 0].mean() * 100.0), 2),
            "12_to_36m_pct": round(float(y_bin[dur_bin == 1].mean() * 100.0), 2),
            "gt_36m_pct": round(float(y_bin[dur_bin == 2].mean() * 100.0), 2),
        },
        "top_decile_check": {
            "p_hat_p90_threshold": round(top_dec_thr, 4),
            "realized_p10_within_top_decile": round(top_dec_p10, 4),
        },
        "hierarchical_variance_decomposition": {
            "interpretation": "In-sample additive fixed-effects residual-variance summaries using rank-adjusted df = n - rank(X) (unadjusted ddof=1 values retained alongside for transparency); descriptive only and not causal ceilings or cross-validated upper bounds.",
            "site_only": _ols_residual_variance(df, y, log_dur_z, ["site_key"]),
            "site_plus_log_duration": _ols_residual_variance(df, y, log_dur_z, ["site_key", "_log_dur"]),
            "site_plus_species": _ols_residual_variance(df, y, log_dur_z, ["site_key", "species_canonical"]),
            "site_plus_species_plus_log_duration": _ols_residual_variance(
                df, y, log_dur_z, ["site_key", "species_canonical", "_log_dur"]
            ),
            "site_plus_species_plus_log_duration_disaggregated_empty": _ols_residual_variance(
                df_disagg, y, log_dur_z, ["site_key", "_species_disagg", "_log_dur"]
            ),
            "replicate_cell_estimate": {
                "note": "Pooled unbiased variance across replicate (site, species, duration_months) cells; subset of rows and includes binomial sampling noise.",
                "n_replicate_cells": int(len(rep_idx)),
                "n_rows_in_replicate_cells": int(len(rep_df)),
                "n_replicate_cells_with_empty_species": int(len(rep_empty_idx)),
                "n_rows_in_empty_species_replicate_cells": n_empty_rep_rows,
                "pooled_within_cell_variance": round(var_cell, 5),
                "pct_of_total_variance": round((var_cell / tot_var) * 100.0, 2),
            },
            "replicate_cell_estimate_excluding_empty_species": {
                "note": "Sensitivity excluding the 21 empty-species replicate cells (71 rows).",
                "n_replicate_cells": int(len(rep_nonempty_idx)),
                "n_rows_in_replicate_cells": int(len(rep_ne_df)),
                "pooled_within_cell_variance": round(var_cell_ne, 5),
                "pct_of_total_variance": round((var_cell_ne / tot_var) * 100.0, 2),
            },
        },
        "exploratory_onesided_conformal_grid": {
            "bootstrap_draws": 2000,
            "bootstrap_seed": PRIMARY_SEED,
            "note": "Post-hoc exploratory sensitivity grid evaluated after pre-specified two-sided alpha=0.10 deferred 100% of queries.",
            "unstratified_010": _eval_onesided_bootstrap(y, p, blk, aoa, dur, sites, 0.10, False),
            "unstratified_020": _eval_onesided_bootstrap(y, p, blk, aoa, dur, sites, 0.20, False),
            "mondrian_dur_010": _eval_onesided_bootstrap(y, p, blk, aoa, dur, sites, 0.10, True),
            "mondrian_dur_015": _eval_onesided_bootstrap(y, p, blk, aoa, dur, sites, 0.15, True),
            "mondrian_dur_020": _eval_onesided_bootstrap(y, p, blk, aoa, dur, sites, 0.20, True),
            "mondrian_dur_025": _eval_onesided_bootstrap(y, p, blk, aoa, dur, sites, 0.25, True),
            "mondrian_dur_030": _eval_onesided_bootstrap(y, p, blk, aoa, dur, sites, 0.30, True),
        },
    }
    write_json(out_path, payload)
    return payload


if __name__ == "__main__":
    res = run_posthoc_diagnostics()
    print(json.dumps(res["hierarchical_variance_decomposition"], indent=2))
    print(f"WROTE {OUT_PATH}")
