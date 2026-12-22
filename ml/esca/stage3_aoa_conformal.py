"""Stage 3: SHAP-Weighted Area of Applicability (AOA) & Spatial Conformal Three-Way Abstention."""

from __future__ import annotations

from dataclasses import dataclass
from decimal import Decimal
import math
from typing import Any

import numpy as np
from scipy.spatial.distance import cdist
from scipy.stats import norm
from sklearn.linear_model import Ridge
from sklearn.metrics import roc_auc_score
from sklearn.model_selection import GroupKFold, KFold
from sklearn.preprocessing import StandardScaler


@dataclass
class AOAResult:
    train_di_threshold: float
    mean_train_pair_dist: float
    weights: np.ndarray
    train_mean: np.ndarray
    train_std: np.ndarray
    x_train_weighted: np.ndarray


@dataclass
class EscaConformalCalibrator:
    alpha: float
    aoa_threshold: float
    gamma: float
    beta: float
    sigma_med: float
    q_cal: float
    scaler: StandardScaler
    reg: Ridge


def fit_aoa(
    x_train: np.ndarray,
    shap_importance: np.ndarray,
    groups: np.ndarray | None = None,
) -> AOAResult:
    """Fit Meyer & Pebesma (2021) predictor-space Area of Applicability strictly on training data.

    When `groups` (e.g., site identifiers or CV folds) are passed, within-group replicate
    distances are masked to +inf as specified by Meyer & Pebesma (2021) so identical site
    profiles do not collapse the Q3 + 1.5*IQR outlier threshold toward zero.
    """
    w = np.asarray(shap_importance, dtype=float)
    w = np.maximum(w, 0.0)
    if w.sum() <= 0:
        w = np.ones_like(w) / len(w)
    else:
        w = w / w.sum()

    mu = np.nanmean(x_train, axis=0)
    sd = np.nanstd(x_train, axis=0)
    sd = np.where(sd < 1e-6, 1.0, sd)

    z = (np.where(np.isnan(x_train), mu, x_train) - mu) / sd
    zw = z * np.sqrt(w)

    # Mean pairwise training distance & cross-group minimum training distance
    d_mat = cdist(zw, zw, metric="euclidean")
    n = zw.shape[0]
    if n > 1:
        upper = d_mat[np.triu_indices(n, k=1)]
        mean_dist = float(max(np.mean(upper), 1e-6))
    else:
        mean_dist = 1.0

    np.fill_diagonal(d_mat, np.inf)
    if groups is not None and len(groups) == n:
        g_arr = np.asarray(groups).astype(str)
        same_g = g_arr[:, None] == g_arr[None, :]
        # Only mask within-group when every row has at least one other group
        has_cross = np.any(~same_g, axis=1)
        mask_mat = same_g & has_cross[:, None]
        d_mat[mask_mat] = np.inf
    nn_dist = np.min(d_mat, axis=1) / mean_dist
    q1, q3 = np.percentile(nn_dist, [25.0, 75.0])
    iqr = float(q3 - q1)
    threshold = float(q3 + 1.5 * iqr)

    return AOAResult(
        train_di_threshold=threshold,
        mean_train_pair_dist=mean_dist,
        weights=w,
        train_mean=mu,
        train_std=sd,
        x_train_weighted=zw,
    )


def score_aoa(aoa: AOAResult, x_query: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    """Return Dissimilarity Index (DI) and boolean inside_AOA indicator for query samples."""
    z = (np.where(np.isnan(x_query), aoa.train_mean, x_query) - aoa.train_mean) / aoa.train_std
    zw = z * np.sqrt(aoa.weights)
    dists = cdist(zw, aoa.x_train_weighted, metric="euclidean")
    di = np.min(dists, axis=1) / aoa.mean_train_pair_dist
    inside = di <= aoa.train_di_threshold
    return di, inside


def finite_sample_conformal_quantile(scores: np.ndarray, alpha: float) -> float:
    """Exact finite-sample ceil((n + 1)(1 - alpha)) conformal order statistic."""
    arr = np.asarray(scores, dtype=float)
    n = len(arr)
    if n == 0:
        return 0.5
    s_sorted = np.sort(arr)
    k = math.ceil(Decimal(n + 1) * (Decimal("1") - Decimal(str(alpha))))
    if k <= 0:
        return float(s_sorted[0])
    if k > n:
        return float("inf")
    return float(s_sorted[k - 1])


def _build_difficulty_features(
    p: np.ndarray,
    std: np.ndarray,
    dur_months: np.ndarray | None = None,
) -> np.ndarray:
    """Strictly predictive observable features for cross-fitted conditional residual scaling."""
    p_c = np.clip(np.asarray(p, dtype=float), 1e-4, 1.0 - 1e-4)
    s_c = np.clip(np.asarray(std, dtype=float), 0.02, 1.0)
    binom_var = p_c * (1.0 - p_c)
    binom_std = np.sqrt(np.clip(binom_var, 0.01, 0.25))
    dur = (
        np.log1p(np.maximum(np.asarray(dur_months, dtype=float), 1.0))
        if dur_months is not None
        else np.full(len(p_c), math_log1p_24())
    )
    return np.column_stack([binom_var, binom_std, s_c, dur])


def math_log1p_24() -> float:
    return float(np.log1p(24.0))


def _iter_cal_folds(n: int, y_ref: np.ndarray, groups: np.ndarray | None):
    if groups is not None and len(np.unique(groups)) >= 2:
        n_sp = min(4, int(len(np.unique(groups))))
        return list(GroupKFold(n_splits=n_sp).split(np.zeros((n, 1)), y_ref, groups))
    return list(KFold(n_splits=min(4, max(2, n)), shuffle=True, random_state=42).split(np.zeros((n, 1))))


def fit_esca_conformal_calibrator(
    y_cal: np.ndarray,
    p_cal: np.ndarray,
    std_cal: np.ndarray,
    di_cal: np.ndarray,
    aoa_threshold: float = 1.0,
    dur_cal: np.ndarray | None = None,
    cal_groups: np.ndarray | None = None,
    alpha: float = 0.10,
) -> EscaConformalCalibrator:
    """Fit shrunk heteroscedastic + normalized-AOA conformal calibrator via nested CV strictly on `cal`.

    Combines a cross-fitted Ridge residual-difficulty model over [p(1-p), sqrt(p(1-p)), std_gpboost, log(1+duration)]
    with normalized Meyer & Pebesma Dissimilarity Index ratio (di / aoa_threshold).
    Shrinkage (gamma, beta) in {0..1} x {0..0.5} is chosen by nested CV over `cal_groups` minimizing Winkler score,
    automatically falling back to homoscedastic split conformal (gamma=0, beta=0) if variance shifts out-of-sample.
    """
    res_cal = np.abs(np.asarray(y_cal, dtype=float) - np.asarray(p_cal, dtype=float))
    x_cal = _build_difficulty_features(p_cal, std_cal, dur_cal)
    folds = _iter_cal_folds(len(res_cal), res_cal, cal_groups)

    sig_cal = np.zeros(len(res_cal))
    for tr, va in folds:
        sc = StandardScaler()
        reg = Ridge(alpha=50.0).fit(sc.fit_transform(x_cal[tr]), res_cal[tr])
        sig_cal[va] = np.clip(reg.predict(sc.transform(x_cal[va])), 0.05, 0.50)

    sc_full = StandardScaler()
    reg_full = Ridge(alpha=50.0).fit(sc_full.fit_transform(x_cal), res_cal)
    sig_med = max(float(np.median(sig_cal)), 1e-4)
    dr_cal = np.asarray(di_cal, dtype=float) / max(float(aoa_threshold), 1e-6)

    best_w = float("inf")
    best_gamma = 0.0
    best_beta = 0.0
    for gamma in (0.0, 0.25, 0.50, 0.75, 1.0):
        for beta in (0.0, 0.10, 0.25, 0.50):
            ws = []
            for tr, va in folds:
                m_tr = ((sig_cal[tr] / sig_med) ** gamma) * (1.0 + beta * np.maximum(0.0, dr_cal[tr] - 1.0))
                m_va = ((sig_cal[va] / sig_med) ** gamma) * (1.0 + beta * np.maximum(0.0, dr_cal[va] - 1.0))
                q = finite_sample_conformal_quantile(res_cal[tr] / m_tr, alpha)
                lo = np.clip(p_cal[va] - q * m_va, 0.0, 1.0)
                hi = np.clip(p_cal[va] + q * m_va, 0.0, 1.0)
                w = (hi - lo) + (2.0 / alpha) * (
                    np.maximum(0.0, lo - y_cal[va]) + np.maximum(0.0, y_cal[va] - hi)
                )
                ws.append(float(np.mean(w)))
            mean_w = float(np.mean(ws))
            if mean_w < best_w:
                best_w = mean_w
                best_gamma = float(gamma)
                best_beta = float(beta)

    m_cal = ((sig_cal / sig_med) ** best_gamma) * (1.0 + best_beta * np.maximum(0.0, dr_cal - 1.0))
    q_cal = finite_sample_conformal_quantile(res_cal / m_cal, alpha)
    return EscaConformalCalibrator(
        alpha=float(alpha),
        aoa_threshold=max(float(aoa_threshold), 1e-6),
        gamma=best_gamma,
        beta=best_beta,
        sigma_med=sig_med,
        q_cal=q_cal,
        scaler=sc_full,
        reg=reg_full,
    )


def predict_esca_conformal_bounds(
    calibrator: EscaConformalCalibrator,
    p_query: np.ndarray,
    std_query: np.ndarray,
    di_query: np.ndarray,
    dur_query: np.ndarray | None = None,
) -> tuple[np.ndarray, np.ndarray]:
    """Compute finite-sample calibrated lower/upper conformal prediction bounds."""
    x_q = _build_difficulty_features(p_query, std_query, dur_query)
    sig_q = np.clip(calibrator.reg.predict(calibrator.scaler.transform(x_q)), 0.05, 0.50)
    dr_q = np.asarray(di_query, dtype=float) / calibrator.aoa_threshold
    mult = ((sig_q / calibrator.sigma_med) ** calibrator.gamma) * (
        1.0 + calibrator.beta * np.maximum(0.0, dr_q - 1.0)
    )
    half = calibrator.q_cal * mult
    lo = np.clip(np.asarray(p_query, dtype=float) - half, 0.0, 1.0)
    hi = np.clip(np.asarray(p_query, dtype=float) + half, 0.0, 1.0)
    return lo, hi


def summarize_conformal_interval(
    y_test: np.ndarray,
    p_test: np.ndarray,
    lo: np.ndarray,
    hi: np.ndarray,
    inside_aoa_test: np.ndarray,
    alpha: float,
    label: str,
    decision_threshold: float = 0.50,
) -> dict[str, Any]:
    """Compute marginal, AOA-stratified, three-way deferral, and risk-coverage conformal interval metrics."""
    res_test = np.abs(y_test - p_test)
    cov = (y_test >= lo) & (y_test <= hi)
    width = hi - lo
    winkler = width + (2.0 / alpha) * (np.maximum(0.0, lo - y_test) + np.maximum(0.0, y_test - hi))
    in_mask = inside_aoa_test.astype(bool)
    out_mask = ~in_mask

    rec = (in_mask) & (lo >= decision_threshold)
    excl = hi < decision_threshold
    defer = (~rec) & (~excl)

    rec_acc = float(np.mean((y_test[rec] >= decision_threshold))) if rec.any() else None
    excl_rate = float(np.mean((y_test[excl] >= decision_threshold))) if excl.any() else None

    large_err = (res_test > 0.25).astype(int)
    err_auroc = float(roc_auc_score(large_err, width)) if len(np.unique(large_err)) > 1 else None

    order = np.argsort(width)
    sorted_se = (y_test[order] - p_test[order]) ** 2
    cum_mse = np.cumsum(sorted_se) / np.arange(1, len(sorted_se) + 1)
    cov_grid = np.arange(1, len(sorted_se) + 1) / len(sorted_se)
    mask_rc = cov_grid >= 0.20
    aurc = float(np.trapezoid(cum_mse[mask_rc], cov_grid[mask_rc])) if mask_rc.sum() > 1 else float(np.mean(sorted_se))

    return {
        "method": label,
        "target_coverage": round(1.0 - alpha, 3),
        "marginal_coverage": round(float(np.mean(cov)), 4),
        "mean_width": round(float(np.mean(width)), 4),
        "winkler_score": round(float(np.mean(winkler)), 4),
        "inside_aoa_count": int(in_mask.sum()),
        "outside_aoa_count": int(out_mask.sum()),
        "inside_aoa_coverage": round(float(np.mean(cov[in_mask])), 4) if in_mask.any() else None,
        "outside_aoa_coverage": round(float(np.mean(cov[out_mask])), 4) if out_mask.any() else None,
        "inside_aoa_width": round(float(np.mean(width[in_mask])), 4) if in_mask.any() else None,
        "outside_aoa_width": round(float(np.mean(width[out_mask])), 4) if out_mask.any() else None,
        "three_way_recommend_pct": round(float(np.mean(rec) * 100.0), 2),
        "three_way_defer_pct": round(float(np.mean(defer) * 100.0), 2),
        "three_way_exclude_pct": round(float(np.mean(excl) * 100.0), 2),
        "recommend_precision": round(rec_acc, 4) if rec_acc is not None else None,
        "exclude_false_negative_rate": round(excl_rate, 4) if excl_rate is not None else None,
        "large_error_auroc": round(err_auroc, 4) if err_auroc is not None else None,
        "risk_coverage_aurc": round(aurc, 5),
    }


def fit_and_eval_conformal_methods(
    y_cal: np.ndarray,
    p_cal: np.ndarray,
    std_cal: np.ndarray,
    di_cal: np.ndarray,
    y_test: np.ndarray,
    p_test: np.ndarray,
    std_test: np.ndarray,
    di_test: np.ndarray,
    inside_aoa_test: np.ndarray,
    alpha: float = 0.10,
    decision_threshold: float = 0.50,
    aoa_threshold: float = 1.0,
    dur_cal: np.ndarray | None = None,
    dur_test: np.ndarray | None = None,
    cal_groups: np.ndarray | None = None,
) -> dict[str, Any]:
    """Compare raw variance, split conformal, naive GPVar-normalized conformal, and ESCA AOA-conformal."""
    res_cal = np.abs(y_cal - p_cal)
    s_cal = np.clip(std_cal, 0.02, 1.0)
    s_test = np.clip(std_test, 0.02, 1.0)

    # 1. Raw Gaussian Band from GPBoost predictive variance
    z_val = float(norm.ppf(1.0 - alpha / 2.0))
    raw_lo = np.clip(p_test - z_val * std_test, 0.0, 1.0)
    raw_hi = np.clip(p_test + z_val * std_test, 0.0, 1.0)

    # 2. Standard Split Conformal (MAPIE style)
    q_split = finite_sample_conformal_quantile(res_cal, alpha)
    split_lo = np.clip(p_test - q_split, 0.0, 1.0)
    split_hi = np.clip(p_test + q_split, 0.0, 1.0)

    # 3. Naive GP-Variance Locally Weighted Conformal (unshrunk ratio |y-p|/std_gpboost)
    q_gpv = finite_sample_conformal_quantile(res_cal / s_cal, alpha)
    gpv_lo = np.clip(p_test - q_gpv * s_test, 0.0, 1.0)
    gpv_hi = np.clip(p_test + q_gpv * s_test, 0.0, 1.0)

    # 4. Proposed ESCA Shrunk Heteroscedastic + Normalized AOA Conformal (strictly nested CV on cal)
    calibrator = fit_esca_conformal_calibrator(
        y_cal=y_cal,
        p_cal=p_cal,
        std_cal=s_cal,
        di_cal=di_cal,
        aoa_threshold=aoa_threshold,
        dur_cal=dur_cal,
        cal_groups=cal_groups,
        alpha=alpha,
    )
    esca_lo, esca_hi = predict_esca_conformal_bounds(
        calibrator, p_query=p_test, std_query=s_test, di_query=di_test, dur_query=dur_test
    )

    def _summarize(lo: np.ndarray, hi: np.ndarray, label: str) -> dict[str, Any]:
        return summarize_conformal_interval(
            y_test=y_test,
            p_test=p_test,
            lo=lo,
            hi=hi,
            inside_aoa_test=inside_aoa_test,
            alpha=alpha,
            label=label,
            decision_threshold=decision_threshold,
        )

    return {
        "calibrated_aoa_gamma": round(calibrator.gamma, 3),
        "calibrated_aoa_beta": round(calibrator.beta, 3),
        "aoa_threshold_ref": round(calibrator.aoa_threshold, 5),
        "calibrator": calibrator,
        "methods": {
            "raw_gaussian_var": _summarize(raw_lo, raw_hi, "Raw GPBoost Variance Band"),
            "split_conformal": _summarize(split_lo, split_hi, "Standard Split Conformal (MAPIE-style)"),
            "gpvar_conformal": _summarize(gpv_lo, gpv_hi, "Locally Normalized GP-Variance Conformal"),
            "aoa_spatial_conformal": _summarize(esca_lo, esca_hi, "ESCA AOA-Weighted Spatial Conformal (Proposed)"),
        },
        "all_bounds": {
            "raw_gaussian_var": (raw_lo, raw_hi),
            "split_conformal": (split_lo, split_hi),
            "gpvar_conformal": (gpv_lo, gpv_hi),
            "aoa_spatial_conformal": (esca_lo, esca_hi),
        },
        "esca_bounds": {
            "lower": esca_lo,
            "upper": esca_hi,
        },
    }
