"""Stage 2 & 3 Integrated Experiment: ESCA-GPBoost Hierarchical Survival, Baselines, Ablations & Conformal AOA."""

from __future__ import annotations

import json
import math
import time
from typing import Any

import gpboost as gpb
import numpy as np
import pandas as pd
import shap
import torch
import torch.nn as nn
from catboost import CatBoostClassifier
from lightgbm import LGBMRegressor
from scipy.cluster.hierarchy import fcluster, linkage
from scipy.spatial.distance import squareform
from scipy.stats import spearmanr, wilcoxon
from sklearn.ensemble import RandomForestRegressor
from sklearn.impute import SimpleImputer
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import brier_score_loss, roc_auc_score
from sklearn.model_selection import GroupKFold, KFold
from sklearn.preprocessing import OneHotEncoder, StandardScaler
from xgboost import XGBRegressor

from ml.esca.config import ARTIFACTS_DIR, PRIMARY_SEED, PROCESSED_DIR, RANDOM_SEEDS, ensure_directories, write_json
from ml.esca.stage0_evidential_dst import compute_ece
from ml.esca.stage3_aoa_conformal import (
    fit_and_eval_conformal_methods,
    fit_aoa,
    score_aoa,
    summarize_conformal_interval,
)
from ml.esca.terrain_climate_math import haversine_km

STRESS_TAIL_FEATURES = {
    "niche_tail_bio01",
    "niche_tail_bio05",
    "niche_tail_bio06",
    "niche_tail_bio12",
    "niche_tail_cmi",
    "niche_max_tail_exceed",
}

NUMERIC_FEATURE_GROUPS: dict[str, list[str]] = {
    "exposure": ["log_duration_months", "duration_months"],
    "management": [
        "comp_removal",
        "shading",
        "soil_prep",
        "water_reg",
        "fertilisation",
        "protection",
        "treatment",
        "planting_density",
        "planting_sp_no",
        "age_0",
        "height_0",
    ],
    "climate": [
        "clim_temp_mean_c",
        "clim_temp_warmest_max_c",
        "clim_temp_coldest_min_c",
        "clim_thermal_amplitude_c",
        "clim_temp_seasonality_sd",
        "clim_precip_annual_mm",
        "clim_precip_seasonality_cv",
        "clim_precip_driest_quarter_mm",
        "clim_precip_warmest_quarter_mm",
        "clim_pet_annual_mm",
        "clim_ai_fao",
        "clim_ai_dm",
        "clim_cmi",
        "power_et0_annual_mm",
        "power_dry_months_lt100",
        "power_dry_months_bg",
        "power_rh2m_pct",
        "power_solar_mj_m2_day",
        "power_wind_ws2m_ms",
    ],
    "topo_soil": [
        "dem_elev_m",
        "dem_slope_deg",
        "dem_tri_m",
        "dem_tpi_m",
        "dem_aspect_sin",
        "dem_aspect_cos",
        "soil_phh2o_mean",
        "soil_clay_mean",
        "soil_sand_mean",
        "soil_silt_mean",
        "soil_soc_mean",
        "soil_cec_mean",
        "soil_bdod_mean",
        "soil_nitrogen_mean",
        "soil_phh2o_iqr90",
        "soil_clay_iqr90",
        "soil_soc_iqr90",
        "pc_wc_class",
        "pc_jrc_occurrence",
    ],
    "traits": [
        "w_meanWD",
        "is_n_fixing_family",
        "ana_seed_size",
        "ana_ad_ht_m",
    ],
    "treegoer_margins": [
        "treegoer_matched",
        "niche_z_bio01",
        "niche_z_bio05",
        "niche_z_bio06",
        "niche_z_bio07",
        "niche_z_bio12",
        "niche_z_bio15",
        "niche_z_bio17",
        "niche_z_bio18",
        "niche_tail_bio01",
        "niche_tail_bio05",
        "niche_tail_bio06",
        "niche_tail_bio12",
        "niche_tail_cmi",
        "niche_max_tail_exceed",
    ],
}

CATEGORICAL_COLS = ["disturbance", "forest_condition"]


class TabularResNet(nn.Module):
    """Open-source PyTorch Tabular ResNet baseline (Gorishniy et al. NeurIPS 2021 style)."""

    def __init__(self, in_dim: int, width: int = 96) -> None:
        super().__init__()
        self.in_proj = nn.Linear(in_dim, width)
        self.block1 = nn.Sequential(
            nn.BatchNorm1d(width),
            nn.GELU(),
            nn.Dropout(0.15),
            nn.Linear(width, width),
            nn.BatchNorm1d(width),
            nn.GELU(),
            nn.Dropout(0.15),
            nn.Linear(width, width),
        )
        self.block2 = nn.Sequential(
            nn.BatchNorm1d(width),
            nn.GELU(),
            nn.Dropout(0.15),
            nn.Linear(width, width),
            nn.BatchNorm1d(width),
            nn.GELU(),
            nn.Dropout(0.15),
            nn.Linear(width, width),
        )
        self.head = nn.Sequential(nn.BatchNorm1d(width), nn.GELU(), nn.Linear(width, 1))

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        h = self.in_proj(x)
        h = h + self.block1(h)
        h = h + self.block2(h)
        return self.head(h).squeeze(-1)


def fit_tabular_resnet(
    x_tr: np.ndarray,
    y_tr: np.ndarray,
    w_tr: np.ndarray,
    x_te: np.ndarray,
    seed: int = PRIMARY_SEED,
    epochs: int = 75,
) -> np.ndarray:
    """Train weighted BCE-with-logits TabularResNet strictly on scaled training partition."""
    torch.manual_seed(seed)
    np.random.seed(seed)
    sc = StandardScaler()
    xs_tr = sc.fit_transform(x_tr).astype(np.float32)
    xs_te = sc.transform(x_te).astype(np.float32)

    model = TabularResNet(xs_tr.shape[1], width=96)
    opt = torch.optim.AdamW(model.parameters(), lr=2e-3, weight_decay=5e-4)

    tx = torch.from_numpy(xs_tr)
    ty = torch.from_numpy(y_tr.astype(np.float32))
    tw = torch.from_numpy((w_tr / max(float(w_tr.mean()), 1e-6)).astype(np.float32))
    bce = nn.BCEWithLogitsLoss(reduction="none")

    model.train()
    n = len(y_tr)
    bs = min(256, max(64, n // 10))
    for _ in range(epochs):
        perm = np.random.permutation(n)
        for s in range(0, n, bs):
            idx_np = perm[s : s + bs]
            if len(idx_np) < 2:
                continue
            idx = torch.from_numpy(idx_np)
            opt.zero_grad()
            logits = model(tx[idx])
            loss = (bce(logits, ty[idx]) * tw[idx]).mean()
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), 2.0)
            opt.step()

    model.eval()
    with torch.no_grad():
        probs = torch.sigmoid(model(torch.from_numpy(xs_te))).numpy()
    return np.clip(probs, 1e-4, 1.0 - 1e-4)


def _holm_bonferroni(pvals: dict[str, float]) -> dict[str, float]:
    """Exact Holm-Bonferroni step-down adjusted p-values for a family of hypothesis tests."""
    m = len(pvals)
    if m == 0:
        return {}
    items = sorted(pvals.items(), key=lambda kv: kv[1])
    adj: dict[str, float] = {}
    running_max = 0.0
    for rank, (key, p) in enumerate(items):
        val = min(1.0, (m - rank) * float(p))
        running_max = max(running_max, val)
        adj[key] = running_max
    return adj


def compute_banin_site_semivariogram_fine(df: pd.DataFrame) -> dict[str, Any]:
    """Compute fine log-spaced Matheron empirical semivariogram (0-2000 km) over unique sites."""
    sites = (
        df.groupby("site_key", as_index=False)
        .agg({"lat_dec": "first", "lon_dec": "first", "survival_prop": "mean"})
    )
    coords = list(zip(sites["lat_dec"], sites["lon_dec"]))
    vals = sites["survival_prop"].to_numpy()
    n = len(coords)
    dists, half_sq = [], []
    for i in range(n):
        for j in range(i + 1, n):
            dists.append(haversine_km(coords[i][0], coords[i][1], coords[j][0], coords[j][1]))
            half_sq.append(0.5 * ((vals[i] - vals[j]) ** 2))
    dists_arr = np.array(dists)
    hsq_arr = np.array(half_sq)
    sill = float(np.var(vals, ddof=1))
    edges = [0, 10, 25, 50, 100, 200, 500, 1000, 2000]
    bins_out: list[dict[str, Any]] = []
    lags_km: list[float] = []
    gamma_out: list[float] = []
    counts_out: list[int] = []
    for a, b in zip(edges[:-1], edges[1:]):
        m = (dists_arr >= a) & (dists_arr < b)
        if m.any():
            mid = round(0.5 * (a + b), 1)
            g = round(float(hsq_arr[m].mean()), 5)
            cnt = int(m.sum())
            bins_out.append({"lag_min_km": a, "lag_max_km": b, "midpoint_km": mid, "n_pairs": cnt, "gamma": g})
            lags_km.append(mid)
            gamma_out.append(g)
            counts_out.append(cnt)
    return {
        "n_sites": n,
        "sill_variance": round(sill, 5),
        "edges_km": edges,
        "midpoints_km": lags_km,
        "lags_km": lags_km,
        "semivariance": gamma_out,
        "pair_counts": counts_out,
        "bins": bins_out,
    }


def compute_banin_site_semivariogram(df: pd.DataFrame) -> dict[str, Any]:
    """Compute Matheron empirical semivariogram over unique site survival proportions."""
    sites = (
        df.groupby("site_key", as_index=False)
        .agg({"lat_dec": "first", "lon_dec": "first", "survival_prop": "mean"})
    )
    coords = list(zip(sites["lat_dec"], sites["lon_dec"]))
    vals = sites["survival_prop"].to_numpy()
    n = len(coords)
    dists, half_sq = [], []
    for i in range(n):
        for j in range(i + 1, n):
            d = haversine_km(coords[i][0], coords[i][1], coords[j][0], coords[j][1])
            dists.append(d)
            half_sq.append(0.5 * ((vals[i] - vals[j]) ** 2))
    dists_arr = np.array(dists)
    hsq_arr = np.array(half_sq)

    max_dist = 2000.0
    bins = np.linspace(0.0, max_dist, 11)
    sill = float(np.var(vals, ddof=1))
    lags, gamma, counts = [], [], []
    eff_range = max_dist
    found_sill = False
    for b in range(len(bins) - 1):
        mask = (dists_arr >= bins[b]) & (dists_arr < bins[b + 1])
        if mask.any():
            mid = float(0.5 * (bins[b] + bins[b + 1]))
            g = float(hsq_arr[mask].mean())
            lags.append(round(mid, 1))
            gamma.append(round(g, 5))
            counts.append(int(mask.sum()))
            if not found_sill and g >= 0.90 * sill:
                eff_range = mid
                found_sill = True
    return {
        "n_sites": n,
        "sill_variance": round(sill, 5),
        "practical_range_km": round(eff_range, 1),
        "lags_km": lags,
        "semivariance": gamma,
        "pair_counts": counts,
    }


def make_spatial_blocks(df: pd.DataFrame, n_blocks: int = 5) -> np.ndarray:
    """Assign each of the 112 unique sites into 5 geographically cohesive spatial blocks via complete linkage."""
    sites = (
        df.groupby("site_key", as_index=False)
        .agg({"lat_dec": "first", "lon_dec": "first"})
        .reset_index(drop=True)
    )
    n = len(sites)
    dmat = np.zeros((n, n))
    for i in range(n):
        for j in range(i + 1, n):
            d = haversine_km(
                float(sites.loc[i, "lat_dec"]),
                float(sites.loc[i, "lon_dec"]),
                float(sites.loc[j, "lat_dec"]),
                float(sites.loc[j, "lon_dec"]),
            )
            dmat[i, j] = d
            dmat[j, i] = d
    z = linkage(squareform(dmat), method="complete")
    # fcluster 1..k -> 0..k-1
    labels = fcluster(z, t=n_blocks, criterion="maxclust") - 1
    site_to_block = dict(zip(sites["site_key"], labels))
    return df["site_key"].map(site_to_block).to_numpy(dtype=int)


def prepare_fold_matrices(
    df: pd.DataFrame,
    tr_idx: np.ndarray,
    te_idx: np.ndarray,
    include_groups: tuple[str, ...] = ("exposure", "management", "climate", "topo_soil", "traits", "treegoer_margins"),
    include_cats: bool = True,
) -> tuple[np.ndarray, np.ndarray, list[str], list[int]]:
    """Preprocess numeric + missingness indicators + categorical features strictly on training fold."""
    num_cols: list[str] = []
    for grp in include_groups:
        for col in NUMERIC_FEATURE_GROUPS.get(grp, []):
            if col in df.columns:
                num_cols.append(col)

    raw_tr = df.iloc[tr_idx][num_cols].astype(float).to_numpy()
    raw_te = df.iloc[te_idx][num_cols].astype(float).to_numpy()

    imp = SimpleImputer(strategy="median", keep_empty_features=True)
    x_num_tr = imp.fit_transform(raw_tr)
    x_num_te = imp.transform(raw_te)

    # Track explicit missingness flags strictly for numeric columns with NaN in training fold
    miss_cols = [idx for idx, c in enumerate(num_cols) if np.isnan(raw_tr[:, idx]).any()]
    feat_names = list(num_cols)
    if miss_cols:
        miss_tr = np.isnan(raw_tr[:, miss_cols]).astype(float)
        miss_te = np.isnan(raw_te[:, miss_cols]).astype(float)
        x_num_tr = np.hstack([x_num_tr, miss_tr])
        x_num_te = np.hstack([x_num_te, miss_te])
        feat_names.extend([f"isna_{num_cols[idx]}" for idx in miss_cols])

    if include_cats:
        avail_cats = [c for c in CATEGORICAL_COLS if c in df.columns]
        if avail_cats:
            ohe = OneHotEncoder(handle_unknown="ignore", sparse_output=False)
            c_tr = ohe.fit_transform(df.iloc[tr_idx][avail_cats].fillna("UNKNOWN").astype(str))
            c_te = ohe.transform(df.iloc[te_idx][avail_cats].fillna("UNKNOWN").astype(str))
            x_num_tr = np.hstack([x_num_tr, c_tr])
            x_num_te = np.hstack([x_num_te, c_te])
            feat_names.extend(list(ohe.get_feature_names_out(avail_cats)))

    mono = [-1 if name in STRESS_TAIL_FEATURES else 0 for name in feat_names]
    return x_num_tr.astype(np.float64), x_num_te.astype(np.float64), feat_names, mono


def clean_species_re_series(df: pd.DataFrame) -> pd.Series:
    """Disaggregate empty/unresolved species strings into unique study-row IDs so they do not pool globally."""
    sp = df["species_canonical"].fillna("").astype(str).str.strip()
    study = df["study"].fillna("UNKNOWN").astype(str).str.strip()
    empty = sp == ""
    return pd.Series(
        np.where(empty, [f"UNRESOLVED_{st}_{idx}" for st, idx in zip(study, df.index)], sp),
        index=df.index,
    )


def compute_survival_metrics(
    y_true: np.ndarray,
    y_pred: np.ndarray,
    n_monitored: np.ndarray,
    coords_lat_lon: np.ndarray | None = None,
) -> dict[str, Any]:
    """Compute weighted & unweighted proper scoring rules, calibration, Spearman rank, and residual Moran I."""
    p = np.clip(y_pred.astype(float), 1e-4, 1.0 - 1e-4)
    y = np.clip(y_true.astype(float), 0.0, 1.0)
    # Cap extreme cohort weights at 200 (Winsorized statistical weight) AND also report raw weighted Brier
    w = np.clip(n_monitored.astype(float), 1.0, 200.0)
    w_norm = w / w.sum()

    se = (p - y) ** 2
    ae = np.abs(p - y)
    ce = -(y * np.log(p) + (1.0 - y) * np.log(1.0 - p))

    w_brier = float(np.sum(w_norm * se))
    w_rmse = float(math.sqrt(w_brier))
    w_mae = float(np.sum(w_norm * ae))
    w_logloss = float(np.sum(w_norm * ce))

    u_brier = float(np.mean(se))
    u_rmse = float(math.sqrt(u_brier))
    u_mae = float(np.mean(ae))
    rho = float(spearmanr(y, p).statistic) if len(np.unique(p)) > 1 else 0.0

    # Binary viability classification AUC / ECE at 0.50 survival threshold
    y_bin = (y >= 0.50).astype(int)
    auc50 = float(roc_auc_score(y_bin, p)) if len(np.unique(y_bin)) > 1 else None
    ece50 = compute_ece(y_bin, p)

    # Residual Moran's I across unique spatial sites using inverse-distance weights (<= 500km)
    moran_i = None
    if coords_lat_lon is not None:
        df_tmp = pd.DataFrame({"lat": coords_lat_lon[:, 0], "lon": coords_lat_lon[:, 1], "res": y - p})
        sg = df_tmp.groupby(["lat", "lon"], as_index=False)["res"].mean()
        if len(sg) >= 8:
            z = sg["res"].to_numpy() - sg["res"].mean()
            denom = float(np.sum(z ** 2))
            if denom > 1e-12:
                m_pts = sg[["lat", "lon"]].to_numpy()
                ns = len(m_pts)
                w_mat = np.zeros((ns, ns))
                for i in range(ns):
                    for j in range(i + 1, ns):
                        dkm = haversine_km(m_pts[i, 0], m_pts[i, 1], m_pts[j, 0], m_pts[j, 1])
                        if 0.0 < dkm <= 500.0:
                            wt = 1.0 / max(dkm, 1.0)
                            w_mat[i, j] = wt
                            w_mat[j, i] = wt
                s0 = float(w_mat.sum())
                if s0 > 0:
                    moran_i = float((ns / s0) * (z @ w_mat @ z) / denom)

    return {
        "weighted_brier": round(w_brier, 5),
        "weighted_rmse": round(w_rmse, 5),
        "weighted_mae": round(w_mae, 5),
        "weighted_logloss": round(w_logloss, 5),
        "unweighted_brier": round(u_brier, 5),
        "unweighted_rmse": round(u_rmse, 5),
        "unweighted_mae": round(u_mae, 5),
        "spearman_rho": round(rho, 4),
        "viability50_roc_auc": round(auc50, 4) if auc50 is not None else None,
        "viability50_ece": round(ece50, 4),
        "residual_moran_i": round(moran_i, 4) if moran_i is not None else None,
    }


def _train_predict_all_models_fold(
    df: pd.DataFrame,
    tr_idx: np.ndarray,
    te_idx: np.ndarray,
    seed: int = PRIMARY_SEED,
    include_groups: tuple[str, ...] = ("exposure", "management", "climate", "topo_soil", "traits", "treegoer_margins"),
    run_baselines: bool = True,
    compute_shap: bool = False,
) -> dict[str, Any]:
    """Fit all comparative survival models strictly on tr_idx and predict on te_idx under matched trial caps."""
    x_tr, x_te, feat_names, mono = prepare_fold_matrices(df, tr_idx, te_idx, include_groups=include_groups)
    y_tr = df.iloc[tr_idx]["survival_prop"].to_numpy(dtype=float)
    w_tr_raw = df.iloc[tr_idx]["n_monitored"].to_numpy(dtype=float)
    # Match Winsorized effective trial weights (cap=25) uniformly across all comparative models
    trials_tr = np.clip(np.round(w_tr_raw), 1.0, 25.0)
    y_bb = np.clip(y_tr, 0.02, 0.98)

    lat_tr = df.iloc[tr_idx]["lat_dec"].to_numpy(dtype=float)
    lon_tr = df.iloc[tr_idx]["lon_dec"].to_numpy(dtype=float)
    lat_te = df.iloc[te_idx]["lat_dec"].to_numpy(dtype=float)
    lon_te = df.iloc[te_idx]["lon_dec"].to_numpy(dtype=float)

    sp_clean = clean_species_re_series(df)
    re_tr = np.column_stack([df.iloc[tr_idx]["study"].astype(str).to_numpy(), sp_clean.iloc[tr_idx].to_numpy()])
    re_te = np.column_stack([df.iloc[te_idx]["study"].astype(str).to_numpy(), sp_clean.iloc[te_idx].to_numpy()])

    preds: dict[str, np.ndarray] = {}
    gpb_bb_std = np.full(len(te_idx), 0.15)
    gpb_bin_std = np.full(len(te_idx), 0.15)

    # 1. ESCA-GPBoost (Two-Step Empirical Profile Beta-Binomial with Crossed Study/Species RE + Monotonic Tree Boosting)
    def _fit_pred_bb(cap_trials: float, lr_val: float, max_d: int) -> tuple[np.ndarray, np.ndarray]:
        tb = np.clip(np.round(w_tr_raw), 1.0, cap_trials)
        gp_phi = gpb.GPModel(
            group_data=re_tr,
            likelihood="beta_binomial",
            weights=tb,
            num_parallel_threads=1,
            seed=seed,
        )
        gp_phi.set_optim_params(params={"optimizer_cov": "nelder_mead", "maxit": 40, "delta_rel_conv": 1e-3})
        gp_phi.fit(y=y_bb, X=np.ones((len(y_bb), 1)))
        phi_hat = float(gp_phi.get_aux_pars().iloc[0, 0])

        gp_bb = gpb.GPModel(
            group_data=re_tr,
            likelihood="beta_binomial",
            weights=tb,
            num_parallel_threads=1,
            seed=seed,
        )
        gp_bb.set_optim_params(params={
            "optimizer_cov": "nelder_mead",
            "init_aux_pars": [phi_hat],
            "estimate_aux_pars": False,
            "maxit": 35,
            "delta_rel_conv": 1e-3,
        })
        bst_bb = gpb.train(
            params={
                "learning_rate": lr_val,
                "max_depth": max_d,
                "num_leaves": 24,
                "min_data_in_leaf": 20,
                "lambda_l2": 3.0,
                "feature_fraction": 0.85,
                "monotone_constraints": mono,
                "seed": seed,
                "deterministic": True,
                "force_col_wise": True,
                "num_threads": 1,
                "verbose": -1,
            },
            train_set=gpb.Dataset(x_tr, label=y_bb),
            gp_model=gp_bb,
            num_boost_round=140,
            verbose_eval=False,
        )
        pred_bb = bst_bb.predict(
            data=x_te,
            group_data_pred=re_te,
            predict_var=False,
            pred_latent=False,
        )
        pred_lat = bst_bb.predict(
            data=x_te,
            group_data_pred=re_te,
            predict_var=True,
            pred_latent=True,
        )
        p_out = np.clip(np.asarray(pred_bb["response_mean"]), 1e-4, 1.0 - 1e-4)
        var_lat = np.maximum(np.asarray(pred_lat["random_effect_cov"]), 1e-6)
        s_out = np.clip(p_out * (1.0 - p_out) * np.sqrt(var_lat), 0.02, 1.0)
        return p_out, s_out

    try:
        preds["esca_gpboost_betabinomial"], gpb_bb_std = _fit_pred_bb(25.0, 0.04, 5)
    except Exception as exc:
        # Rare GPBoost Laplace Nelder-Mead step retry with conservative trial cap & shallower learning rate
        print(f"    [WARN] GPBoost BB retry triggered (seed={seed}, cap=15, lr=0.03, depth=4): {exc}", flush=True)
        preds["esca_gpboost_betabinomial"], gpb_bb_std = _fit_pred_bb(15.0, 0.03, 4)

    # Compute TreeSHAP importances strictly on training data from fixed-effects LightGBM proxy
    shap_weights = np.ones(x_tr.shape[1]) / x_tr.shape[1]
    if run_baselines:
        # 2. ESCA-GPBoost Binomial-Logit (ablation without Beta-Binomial overdispersion)
        gp_bin = gpb.GPModel(
            group_data=re_tr,
            likelihood="binomial_logit",
            weights=trials_tr,
            num_parallel_threads=1,
            seed=seed,
        )
        bst_bin = gpb.train(
            params={
                "learning_rate": 0.04,
                "max_depth": 5,
                "num_leaves": 24,
                "min_data_in_leaf": 20,
                "lambda_l2": 3.0,
                "feature_fraction": 0.85,
                "monotone_constraints": mono,
                "seed": seed,
                "deterministic": True,
                "force_col_wise": True,
                "num_threads": 1,
                "verbose": -1,
            },
            train_set=gpb.Dataset(x_tr, label=y_tr),
            gp_model=gp_bin,
            num_boost_round=140,
            verbose_eval=False,
        )
        pred_bin = bst_bin.predict(
            data=x_te,
            group_data_pred=re_te,
            predict_var=True,
            pred_latent=False,
        )
        preds["esca_gpboost_binomial"] = np.clip(np.asarray(pred_bin["response_mean"]), 1e-4, 1.0 - 1e-4)
        gpb_bin_std = np.sqrt(np.maximum(np.asarray(pred_bin["response_var"]), 1e-6))

        preds["null_mean"] = np.full(len(te_idx), float(np.average(y_tr, weights=trials_tr)))

        # Regularized Binomial GLM / Weighted Logistic on binary thresholded targets + trial counts?
        # Expand weighted (x, 1) with weight n_alive and (x, 0) with weight n_dead -> exact binomial MLE without touching test data!
        sc = StandardScaler()
        xs_tr = sc.fit_transform(x_tr)
        xs_te = sc.transform(x_te)
        x_glm = np.vstack([xs_tr, xs_tr])
        y_glm = np.concatenate([np.ones(len(tr_idx)), np.zeros(len(tr_idx))])
        w_glm = np.concatenate([y_tr * trials_tr, (1.0 - y_tr) * trials_tr])
        glm = LogisticRegression(C=0.5, max_iter=500)
        glm.fit(x_glm, y_glm, sample_weight=np.maximum(w_glm, 1e-4))
        preds["binomial_glm_ridge"] = np.clip(glm.predict_proba(xs_te)[:, 1], 1e-4, 1.0 - 1e-4)

        # Random Forest
        rf = RandomForestRegressor(n_estimators=200, max_depth=12, min_samples_leaf=5, random_state=seed, n_jobs=1)
        rf.fit(x_tr, y_tr, sample_weight=trials_tr)
        preds["random_forest"] = np.clip(rf.predict(x_te), 1e-4, 1.0 - 1e-4)

        # RFsp (Hengl et al. 2018): RandomForest augmented strictly with Haversine distance columns to unique training sites
        uniq_tr_sites = df.iloc[tr_idx][["lat_dec", "lon_dec"]].drop_duplicates().to_numpy()
        # Subsample to max 30 spatial anchor medoids if needed cleanly
        anchor_step = max(1, len(uniq_tr_sites) // 30)
        anchors = uniq_tr_sites[::anchor_step][:30]

        def _geo_dist_feats(pts: np.ndarray) -> np.ndarray:
            out = np.zeros((len(pts), len(anchors)))
            for a_i, (alat, alon) in enumerate(anchors):
                for r_i, (plat, plon) in enumerate(pts):
                    out[r_i, a_i] = haversine_km(plat, plon, alat, alon)
            return out

        rfsp_tr = np.hstack([x_tr, _geo_dist_feats(np.column_stack([lat_tr, lon_tr]))])
        rfsp_te = np.hstack([x_te, _geo_dist_feats(np.column_stack([lat_te, lon_te]))])
        rfsp = RandomForestRegressor(n_estimators=200, max_depth=12, min_samples_leaf=5, random_state=seed, n_jobs=1)
        rfsp.fit(rfsp_tr, y_tr, sample_weight=trials_tr)
        preds["rfsp_hengl2018"] = np.clip(rfsp.predict(rfsp_te), 1e-4, 1.0 - 1e-4)

        # LightGBM CrossEntropy (flat i.i.d.)
        lgbm_flat = LGBMRegressor(
            objective="cross_entropy",
            n_estimators=180,
            learning_rate=0.04,
            max_depth=5,
            num_leaves=24,
            min_child_samples=20,
            reg_lambda=3.0,
            colsample_bytree=0.85,
            random_state=seed,
            verbose=-1,
        )
        lgbm_flat.fit(x_tr, y_tr, sample_weight=trials_tr)
        preds["lightgbm_flat"] = np.clip(lgbm_flat.predict(x_te), 1e-4, 1.0 - 1e-4)

        # Matched [0.02, 0.98] clipped-target control for fair Laplace-conditioning parity with GPBoost Beta-Binomial
        lgbm_flat_clip = LGBMRegressor(
            objective="cross_entropy",
            n_estimators=180,
            learning_rate=0.04,
            max_depth=5,
            num_leaves=24,
            min_child_samples=20,
            reg_lambda=3.0,
            colsample_bytree=0.85,
            random_state=seed,
            verbose=-1,
        )
        lgbm_flat_clip.fit(x_tr, y_bb, sample_weight=trials_tr)
        preds["lightgbm_flat_clip02_98"] = np.clip(lgbm_flat_clip.predict(x_te), 1e-4, 1.0 - 1e-4)

        # XGBoost
        xgb = XGBRegressor(
            objective="binary:logistic",
            n_estimators=180,
            learning_rate=0.04,
            max_depth=5,
            reg_lambda=3.0,
            colsample_bytree=0.85,
            random_state=seed,
            n_jobs=4,
            verbosity=0,
        )
        xgb.fit(x_tr, y_tr, sample_weight=trials_tr)
        preds["xgboost_logistic"] = np.clip(xgb.predict(x_te), 1e-4, 1.0 - 1e-4)

        # CatBoost CrossEntropy (exact Binomial log-loss on success/failure trial weights)
        x_cb = np.vstack([x_tr, x_tr])
        cb = CatBoostClassifier(
            loss_function="Logloss",
            iterations=220,
            learning_rate=0.04,
            depth=5,
            l2_leaf_reg=3.0,
            random_seed=seed,
            verbose=0,
        )
        cb.fit(x_cb, y_glm, sample_weight=np.maximum(w_glm, 1e-4))
        preds["catboost_crossentropy"] = np.clip(cb.predict_proba(x_te)[:, 1], 1e-4, 1.0 - 1e-4)

        # PyTorch TabularResNet
        preds["tabular_resnet_pytorch"] = fit_tabular_resnet(x_tr, y_tr, trials_tr, x_te, seed=seed)

    if run_baselines or compute_shap:
        # Monotonic LightGBM (drops crossed study/species random effects -> Ablation A1 + TreeSHAP AOA weights)
        lgbm_mono = LGBMRegressor(
            objective="cross_entropy",
            n_estimators=180,
            learning_rate=0.04,
            max_depth=5,
            num_leaves=24,
            min_child_samples=20,
            reg_lambda=3.0,
            colsample_bytree=0.85,
            monotone_constraints=mono,
            random_state=seed,
            verbose=-1,
        )
        lgbm_mono.fit(x_tr, y_tr, sample_weight=trials_tr)
        if run_baselines:
            preds["monotonic_lgbm_a1_no_gp"] = np.clip(lgbm_mono.predict(x_te), 1e-4, 1.0 - 1e-4)
            lgbm_mono_clip = LGBMRegressor(
                objective="cross_entropy",
                n_estimators=180,
                learning_rate=0.04,
                max_depth=5,
                num_leaves=24,
                min_child_samples=20,
                reg_lambda=3.0,
                colsample_bytree=0.85,
                monotone_constraints=mono,
                random_state=seed,
                verbose=-1,
            )
            lgbm_mono_clip.fit(x_tr, y_bb, sample_weight=trials_tr)
            preds["monotonic_lgbm_clip02_98"] = np.clip(lgbm_mono_clip.predict(x_te), 1e-4, 1.0 - 1e-4)

        # TreeSHAP importance strictly on training data for Meyer & Pebesma AOA
        explainer = shap.TreeExplainer(lgbm_mono)
        sub_tr = x_tr[: min(800, len(x_tr))]
        sh_vals = explainer.shap_values(sub_tr)
        shap_weights = np.mean(np.abs(np.asarray(sh_vals)), axis=0)

    return {
        "preds": preds,
        "gpboost_bb_std": gpb_bb_std,
        "gpboost_bin_std": gpb_bin_std,
        "x_tr": x_tr,
        "x_te": x_te,
        "feat_names": feat_names,
        "shap_weights": shap_weights,
        "tr_coords": np.column_stack([lat_tr, lon_tr]),
        "te_coords": np.column_stack([lat_te, lon_te]),
    }


def _evaluate_split_scheme(
    df: pd.DataFrame,
    splits: list[tuple[str, np.ndarray, np.ndarray]],
    run_baselines: bool = True,
    collect_aoa_conformal: bool = False,
) -> dict[str, Any]:
    """Run all models across given (fold_name, tr_idx, te_idx) splits and aggregate OOF metrics + paired Wilcoxon tests."""
    y_all = df["survival_prop"].to_numpy(dtype=float)
    w_all = df["n_monitored"].to_numpy(dtype=float)
    coords_all = df[["lat_dec", "lon_dec"]].to_numpy(dtype=float)

    oof_preds: dict[str, np.ndarray] = {}
    oof_bb_std = np.zeros(len(df))
    oof_di = np.zeros(len(df))
    oof_aoa_thr = np.ones(len(df))
    oof_inside_aoa = np.ones(len(df), dtype=bool)
    covered = np.zeros(len(df), dtype=bool)
    fold_records: list[dict[str, Any]] = []
    min_dists_km: list[float] = []
    shap_accum: dict[str, list[float]] = {}

    for f_i, (fname, tr_idx, te_idx) in enumerate(splits):
        print(f"    -> {fname} (train={len(tr_idx)}, test={len(te_idx)})", flush=True)
        res = _train_predict_all_models_fold(df, tr_idx, te_idx, seed=PRIMARY_SEED + f_i, run_baselines=run_baselines)
        for mname, p in res["preds"].items():
            if mname not in oof_preds:
                oof_preds[mname] = np.zeros(len(df))
            oof_preds[mname][te_idx] = p
        oof_bb_std[te_idx] = res["gpboost_bb_std"]
        covered[te_idx] = True

        # Exact minimum Haversine distance from each test coordinate to closest training site
        tr_c = df.iloc[tr_idx][["lat_dec", "lon_dec"]].drop_duplicates().to_numpy()
        te_c = df.iloc[te_idx][["lat_dec", "lon_dec"]].drop_duplicates().to_numpy()
        for tlat, tlon in te_c:
            md = min(haversine_km(tlat, tlon, alat, alon) for alat, alon in tr_c)
            min_dists_km.append(md)

        if collect_aoa_conformal:
            sw = np.asarray(res["shap_weights"], dtype=float)
            sw_norm = sw / max(float(sw.sum()), 1e-12)
            for fn, sv in zip(res["feat_names"], sw_norm):
                shap_accum.setdefault(fn, []).append(float(sv))
            aoa = fit_aoa(
                res["x_tr"],
                res["shap_weights"],
                groups=df.iloc[tr_idx]["site_key"].astype(str).to_numpy(),
            )
            di_te, in_te = score_aoa(aoa, res["x_te"])
            oof_di[te_idx] = di_te
            oof_aoa_thr[te_idx] = max(float(aoa.train_di_threshold), 1e-6)
            oof_inside_aoa[te_idx] = in_te

        fold_metrics = {
            mname: compute_survival_metrics(y_all[te_idx], p, w_all[te_idx])
            for mname, p in res["preds"].items()
        }
        fold_records.append({"fold": fname, "n_train": int(len(tr_idx)), "n_test": int(len(te_idx)), "metrics": fold_metrics})

    # Overall pooled OOF metrics
    summary_models: dict[str, Any] = {}
    for mname, p_arr in oof_preds.items():
        summary_models[mname] = compute_survival_metrics(
            y_all[covered], p_arr[covered], w_all[covered], coords_lat_lon=coords_all[covered]
        )

    # Paired Wilcoxon signed-rank tests vs ESCA-GPBoost_BetaBinomial across sites (both trial-weighted & unweighted)
    proposed_name = "esca_gpboost_betabinomial"
    wilcoxon_tests: dict[str, Any] = {}
    if proposed_name in oof_preds:
        prop_p = oof_preds[proposed_name][covered]
        prop_sq = (y_all[covered] - prop_p) ** 2
        w_cov = w_all[covered]
        site_ids = df.loc[covered, "site_key"].to_numpy()
        unique_sites = np.unique(site_ids)
        prop_site_w = np.array([np.average(prop_sq[site_ids == sk], weights=w_cov[site_ids == sk]) for sk in unique_sites])
        prop_site_u = np.array([np.mean(prop_sq[site_ids == sk]) for sk in unique_sites])

        for mname, p_arr in oof_preds.items():
            if mname == proposed_name:
                continue
            other_sq = (y_all[covered] - p_arr[covered]) ** 2
            other_site_w = np.array([np.average(other_sq[site_ids == sk], weights=w_cov[site_ids == sk]) for sk in unique_sites])
            other_site_u = np.array([np.mean(other_sq[site_ids == sk]) for sk in unique_sites])
            diff_w = other_site_w - prop_site_w
            diff_u = other_site_u - prop_site_u
            if np.any(diff_w != 0) or np.any(diff_u != 0):
                stat_w = wilcoxon(other_site_w, prop_site_w, alternative="greater") if np.any(diff_w != 0) else None
                stat_u = wilcoxon(other_site_u, prop_site_u, alternative="greater") if np.any(diff_u != 0) else None
                stat_w2 = wilcoxon(other_site_w, prop_site_w, alternative="two-sided") if np.any(diff_w != 0) else None
                stat_u2 = wilcoxon(other_site_u, prop_site_u, alternative="two-sided") if np.any(diff_u != 0) else None
                p_w = float(stat_w.pvalue) if stat_w is not None else 1.0
                p_u = float(stat_u.pvalue) if stat_u is not None else 1.0
                p_w2 = float(stat_w2.pvalue) if stat_w2 is not None else 1.0
                p_u2 = float(stat_u2.pvalue) if stat_u2 is not None else 1.0
                wilcoxon_tests[mname] = {
                    "n_sites": int(len(unique_sites)),
                    "median_weighted_brier_gain": round(float(np.median(diff_w)), 5),
                    "p_value_one_sided": p_w,
                    "p_value_two_sided": p_w2,
                    "p_value_unweighted_one_sided": p_u,
                    "p_value_unweighted_two_sided": p_u2,
                    "significant_0_05": bool(p_w2 < 0.05),
                }

    # Apply exact Holm-Bonferroni correction across all baseline comparisons within this CV regime
    holm_two = _holm_bonferroni({k: v["p_value_two_sided"] for k, v in wilcoxon_tests.items()})
    holm_one = _holm_bonferroni({k: v["p_value_one_sided"] for k, v in wilcoxon_tests.items()})
    for k, p_adj2 in holm_two.items():
        wilcoxon_tests[k]["p_value_two_sided_holm"] = p_adj2
        wilcoxon_tests[k]["p_value_one_sided_holm"] = holm_one[k]
        wilcoxon_tests[k]["significant_0_05_holm"] = bool(p_adj2 < 0.05)

    out: dict[str, Any] = {
        "evaluated_rows": int(covered.sum()),
        "spatial_separation_km": {
            "min_site_to_train_km": round(float(min(min_dists_km)), 2) if min_dists_km else 0.0,
            "median_site_to_train_km": round(float(np.median(min_dists_km)), 2) if min_dists_km else 0.0,
        },
        "models": summary_models,
        "paired_site_wilcoxon_vs_proposed": wilcoxon_tests,
        "folds": fold_records,
    }
    if collect_aoa_conformal:
        shap_summary = [
            {"feature": fn, "mean_norm_abs_shap": round(float(np.mean(vals)), 5), "std_norm_abs_shap": round(float(np.std(vals)), 5)}
            for fn, vals in shap_accum.items()
        ]
        shap_summary.sort(key=lambda r: r["mean_norm_abs_shap"], reverse=True)
        out["treeshap_feature_importance"] = shap_summary[:25]
        out["_oof"] = {
            "covered": covered,
            "oof_preds": oof_preds,
            "oof_bb_std": oof_bb_std,
            "oof_di": oof_di,
            "oof_aoa_thr": oof_aoa_thr,
            "oof_inside_aoa": oof_inside_aoa,
        }
    return out


def run_stage2_and_3_banin() -> dict[str, Any]:
    """Execute full Banin survival benchmarking (Spatial Block, Study Group, LOCO, Random, Ablations, Stage 3 Conformal)."""
    t_total = time.perf_counter()
    ensure_directories()
    df = pd.read_parquet(PROCESSED_DIR / "banin_enriched_cohorts.parquet").reset_index(drop=True)
    semivario = compute_banin_site_semivariogram(df)
    semivario_fine = compute_banin_site_semivariogram_fine(df)

    y_raw_audit = df["survival_prop"].to_numpy(dtype=float)
    dur_raw_audit = df["duration_months"].to_numpy(dtype=float)
    data_audit = {
        "n_rows": int(len(df)),
        "exact_0_or_1_count": int(np.sum((y_raw_audit <= 0.0) | (y_raw_audit >= 1.0))),
        "exact_0_or_1_pct": round(float(np.mean((y_raw_audit <= 0.0) | (y_raw_audit >= 1.0)) * 100.0), 2),
        "outside_02_98_count": int(np.sum((y_raw_audit < 0.02) | (y_raw_audit > 0.98))),
        "outside_02_98_pct": round(float(np.mean((y_raw_audit < 0.02) | (y_raw_audit > 0.98)) * 100.0), 2),
        "duration_months": {
            "min": round(float(np.nanmin(dur_raw_audit)), 2),
            "p10": round(float(np.nanpercentile(dur_raw_audit, 10)), 2),
            "q25": round(float(np.nanpercentile(dur_raw_audit, 25)), 2),
            "median": round(float(np.nanmedian(dur_raw_audit)), 2),
            "mean": round(float(np.nanmean(dur_raw_audit)), 2),
            "q75": round(float(np.nanpercentile(dur_raw_audit, 75)), 2),
            "max": round(float(np.nanmax(dur_raw_audit)), 2),
            "exact_24m_count": int(np.sum(np.isclose(dur_raw_audit, 24.0))),
            "exact_24m_pct": round(float(np.mean(np.isclose(dur_raw_audit, 24.0)) * 100.0), 2),
            "range_12_36m_count": int(np.sum((dur_raw_audit >= 12.0) & (dur_raw_audit <= 36.0))),
            "range_12_36m_pct": round(float(np.mean((dur_raw_audit >= 12.0) & (dur_raw_audit <= 36.0)) * 100.0), 2),
        },
    }

    timings: dict[str, float] = {}

    # 1. Spatial Block CV (5 cohesive clusters across 112 sites)
    t0 = time.perf_counter()
    blocks = make_spatial_blocks(df, n_blocks=5)
    df["spatial_block"] = blocks
    spatial_splits = [
        (f"block_{b}", np.where(blocks != b)[0], np.where(blocks == b)[0])
        for b in sorted(np.unique(blocks))
    ]
    res_spatial = _evaluate_split_scheme(df, spatial_splits, run_baselines=True, collect_aoa_conformal=True)
    treeshap_importance = res_spatial.pop("treeshap_feature_importance", [])
    timings["spatial_block_cv_s"] = round(time.perf_counter() - t0, 2)

    # 2. Study-Group CV (125 studies -> 5 disjoint study folds)
    t0 = time.perf_counter()
    gkf_study = GroupKFold(n_splits=5)
    study_splits = [
        (f"study_fold_{i}", tr, te)
        for i, (tr, te) in enumerate(gkf_study.split(df, df["survival_prop"], df["study"]))
    ]
    res_study = _evaluate_split_scheme(df, study_splits, run_baselines=True, collect_aoa_conformal=False)
    timings["study_group_cv_s"] = round(time.perf_counter() - t0, 2)

    # 3. Leave-One-Country-Out (LOCO across all 9 countries incl. India)
    t0 = time.perf_counter()
    all_countries = [str(c) for c in sorted(df["country"].dropna().unique())]
    loco_splits = [
        (f"LOCO_{cty}", np.where(df["country"] != cty)[0], np.where(df["country"] == cty)[0])
        for cty in all_countries
    ]
    res_loco = _evaluate_split_scheme(df, loco_splits, run_baselines=True, collect_aoa_conformal=True)
    res_loco.pop("treeshap_feature_importance", None)
    timings["loco_country_cv_s"] = round(time.perf_counter() - t0, 2)

    # 4. Naive Random CV (Diagnostic leakage check!)
    t0 = time.perf_counter()
    kf_rand = KFold(n_splits=5, shuffle=True, random_state=PRIMARY_SEED)
    rand_splits = [
        (f"random_fold_{i}", tr, te) for i, (tr, te) in enumerate(kf_rand.split(df))
    ]
    res_random = _evaluate_split_scheme(df, rand_splits, run_baselines=True, collect_aoa_conformal=False)
    timings["naive_random_cv_s"] = round(time.perf_counter() - t0, 2)

    # 5. Representation & Component Ablations (A1-A5) on Spatial Block CV
    t0 = time.perf_counter()
    ablation_configs = {
        "A2_drop_treegoer_margins": ("exposure", "management", "climate", "topo_soil", "traits"),
        "A3_drop_soil_and_dem": ("exposure", "management", "climate", "traits", "treegoer_margins"),
        "A4_drop_exposure_duration": ("management", "climate", "topo_soil", "traits", "treegoer_margins"),
        "A5_drop_functional_traits": ("exposure", "management", "climate", "topo_soil", "treegoer_margins"),
    }
    ablation_results: dict[str, Any] = {
        "full_esca_gpboost": res_spatial["models"]["esca_gpboost_betabinomial"],
    }
    for ab_name, grp_tuple in ablation_configs.items():
        print(f"    -> Ablation {ab_name}", flush=True)
        y_all = df["survival_prop"].to_numpy(dtype=float)
        w_all = df["n_monitored"].to_numpy(dtype=float)
        coords_all = df[["lat_dec", "lon_dec"]].to_numpy(dtype=float)
        oof_p = np.zeros(len(df))
        for f_i, (_, tr_idx, te_idx) in enumerate(spatial_splits):
            res_ab = _train_predict_all_models_fold(
                df, tr_idx, te_idx, seed=PRIMARY_SEED + f_i, include_groups=grp_tuple, run_baselines=False
            )
            oof_p[te_idx] = res_ab["preds"]["esca_gpboost_betabinomial"]
        ablation_results[ab_name] = compute_survival_metrics(y_all, oof_p, w_all, coords_lat_lon=coords_all)
    # Include A1 (drop crossed Study/Species random effects = Monotonic_LightGBM from spatial CV!)
    ablation_results["A1_drop_gp_random_effects"] = res_spatial["models"]["monotonic_lgbm_a1_no_gp"]
    timings["ablations_s"] = round(time.perf_counter() - t0, 2)

    # 6. Multi-seed Stability Verification (5 seeds on Spatial Block CV for Proposed ESCA-GPBoost BetaBinomial)
    t0 = time.perf_counter()
    seed_briers = [res_spatial["models"]["esca_gpboost_betabinomial"]]
    for sd in RANDOM_SEEDS[1:]:
        print(f"    -> Multi-seed check seed={sd}", flush=True)
        oof_sd = np.zeros(len(df))
        for f_i, (_, tr_idx, te_idx) in enumerate(spatial_splits):
            r_sd = _train_predict_all_models_fold(df, tr_idx, te_idx, seed=sd + f_i, run_baselines=False)
            oof_sd[te_idx] = r_sd["preds"]["esca_gpboost_betabinomial"]
        m_sd = compute_survival_metrics(df["survival_prop"].to_numpy(), oof_sd, df["n_monitored"].to_numpy(), coords_lat_lon=df[["lat_dec", "lon_dec"]].to_numpy(dtype=float))
        seed_briers.append(m_sd)
    timings["multi_seed_s"] = round(time.perf_counter() - t0, 2)

    # 7. Stage 3 Conformal + AOA Strict Zero-Test-Leakage Nested Cross-Spatial Calibration & Test Evaluation
    t0 = time.perf_counter()
    def _build_leakfree_cal_oof(cal_idx: np.ndarray, group_vals: np.ndarray, seed_offset: int) -> dict[str, np.ndarray]:
        n_cal = len(cal_idx)
        p_cal = np.zeros(n_cal)
        std_cal = np.zeros(n_cal)
        di_ratio_cal = np.ones(n_cal)
        y_sub = df.iloc[cal_idx]["survival_prop"].to_numpy(dtype=float)
        n_splits = min(5, max(2, len(np.unique(group_vals))))
        gkf_cal = GroupKFold(n_splits=n_splits)
        for i_f, (loc_tr, loc_ev) in enumerate(gkf_cal.split(cal_idx, y_sub, group_vals)):
            tr_abs = cal_idx[loc_tr]
            ev_abs = cal_idx[loc_ev]
            r_in = _train_predict_all_models_fold(
                df, tr_abs, ev_abs, seed=PRIMARY_SEED + seed_offset + i_f, run_baselines=False, compute_shap=True
            )
            p_cal[loc_ev] = r_in["preds"]["esca_gpboost_betabinomial"]
            std_cal[loc_ev] = r_in["gpboost_bb_std"]
            aoa_in = fit_aoa(
                r_in["x_tr"],
                r_in["shap_weights"],
                groups=df.iloc[tr_abs]["site_key"].astype(str).to_numpy(),
            )
            di_ev, _ = score_aoa(aoa_in, r_in["x_te"])
            di_ratio_cal[loc_ev] = di_ev / max(float(aoa_in.train_di_threshold), 1e-6)
        return {"p": p_cal, "std": std_cal, "di_ratio": di_ratio_cal}

    oof_sp = res_spatial.pop("_oof")
    oof_lc = res_loco.pop("_oof")
    y_all = df["survival_prop"].to_numpy(dtype=float)
    dur_all = df["duration_months"].fillna(24.0).to_numpy(dtype=float)
    di_ratio_sp = oof_sp["oof_di"] / np.maximum(oof_sp["oof_aoa_thr"], 1e-6)
    di_ratio_lc = oof_lc["oof_di"] / np.maximum(oof_lc["oof_aoa_thr"], 1e-6)

    conformal_all_blocks: dict[str, Any] = {}
    conformal_spatial_block4: dict[str, Any] = {}
    esca_lo_full = np.zeros(len(df))
    esca_hi_full = np.zeros(len(df))
    method_labels = {
        "raw_gaussian_var": "Raw GPBoost Variance Band",
        "split_conformal": "Standard Split Conformal (MAPIE-style)",
        "gpvar_conformal": "Locally Normalized GP-Variance Conformal",
        "aoa_spatial_conformal": "ESCA AOA-Weighted Spatial Conformal (Proposed)",
    }
    pooled_lo = {k: np.zeros(len(df)) for k in method_labels}
    pooled_hi = {k: np.zeros(len(df)) for k in method_labels}

    alpha_grid = (0.10, 0.15, 0.20, 0.25, 0.30)
    alpha_pooled_lo = {a: np.zeros(len(df)) for a in alpha_grid}
    alpha_pooled_hi = {a: np.zeros(len(df)) for a in alpha_grid}
    alpha_pooled_raw_lo = {a: np.zeros(len(df)) for a in alpha_grid}
    alpha_pooled_raw_hi = {a: np.zeros(len(df)) for a in alpha_grid}
    alpha_pooled_split_lo = {a: np.zeros(len(df)) for a in alpha_grid}
    alpha_pooled_split_hi = {a: np.zeros(len(df)) for a in alpha_grid}

    for b in range(5):
        cal_idx = np.where(blocks != b)[0]
        test_idx = np.where(blocks == b)[0]
        cal_oof = _build_leakfree_cal_oof(cal_idx, blocks[cal_idx], seed_offset=100 * (b + 1))

        for a_val in alpha_grid:
            cr_a = fit_and_eval_conformal_methods(
                y_cal=y_all[cal_idx],
                p_cal=cal_oof["p"],
                std_cal=cal_oof["std"],
                di_cal=cal_oof["di_ratio"],
                y_test=y_all[test_idx],
                p_test=oof_sp["oof_preds"]["esca_gpboost_betabinomial"][test_idx],
                std_test=oof_sp["oof_bb_std"][test_idx],
                di_test=di_ratio_sp[test_idx],
                inside_aoa_test=oof_sp["oof_inside_aoa"][test_idx],
                alpha=a_val,
                aoa_threshold=1.0,
                dur_cal=dur_all[cal_idx],
                dur_test=dur_all[test_idx],
                cal_groups=blocks[cal_idx],
            )
            alpha_pooled_lo[a_val][test_idx] = cr_a["esca_bounds"]["lower"]
            alpha_pooled_hi[a_val][test_idx] = cr_a["esca_bounds"]["upper"]
            alpha_pooled_raw_lo[a_val][test_idx] = cr_a["all_bounds"]["raw_gaussian_var"][0]
            alpha_pooled_raw_hi[a_val][test_idx] = cr_a["all_bounds"]["raw_gaussian_var"][1]
            alpha_pooled_split_lo[a_val][test_idx] = cr_a["all_bounds"]["split_conformal"][0]
            alpha_pooled_split_hi[a_val][test_idx] = cr_a["all_bounds"]["split_conformal"][1]

            if abs(a_val - 0.10) < 1e-9:
                esca_lo_full[test_idx] = cr_a["esca_bounds"]["lower"]
                esca_hi_full[test_idx] = cr_a["esca_bounds"]["upper"]
                for mk, (blo, bhi) in cr_a["all_bounds"].items():
                    pooled_lo[mk][test_idx] = blo
                    pooled_hi[mk][test_idx] = bhi
                conformal_all_blocks[f"block_{b}"] = {
                    k: v for k, v in cr_a.items() if k not in ("esca_bounds", "all_bounds", "calibrator")
                }
                if b == 4:
                    conformal_spatial_block4["alpha_0.1"] = conformal_all_blocks["block_4"]
            elif b == 4 and abs(a_val - 0.20) < 1e-9:
                conformal_spatial_block4["alpha_0.2"] = {
                    k: v for k, v in cr_a.items() if k not in ("esca_bounds", "all_bounds", "calibrator")
                }

    conformal_pooled_5fold = {
        "rows": len(df),
        "methods": {
            mk: summarize_conformal_interval(
                y_test=y_all,
                p_test=oof_sp["oof_preds"]["esca_gpboost_betabinomial"],
                lo=pooled_lo[mk],
                hi=pooled_hi[mk],
                inside_aoa_test=oof_sp["oof_inside_aoa"],
                alpha=0.10,
                label=mlabel,
            )
            for mk, mlabel in method_labels.items()
        },
    }
    alpha_frontier_pooled = {
        f"{a_val:.2f}": {
            "alpha": a_val,
            "target_coverage": round(1.0 - a_val, 2),
            "aoa_spatial_conformal": summarize_conformal_interval(
                y_test=y_all,
                p_test=oof_sp["oof_preds"]["esca_gpboost_betabinomial"],
                lo=alpha_pooled_lo[a_val],
                hi=alpha_pooled_hi[a_val],
                inside_aoa_test=oof_sp["oof_inside_aoa"],
                alpha=a_val,
                label=method_labels["aoa_spatial_conformal"],
            ),
            "split_conformal": summarize_conformal_interval(
                y_test=y_all,
                p_test=oof_sp["oof_preds"]["esca_gpboost_betabinomial"],
                lo=alpha_pooled_split_lo[a_val],
                hi=alpha_pooled_split_hi[a_val],
                inside_aoa_test=oof_sp["oof_inside_aoa"],
                alpha=a_val,
                label=method_labels["split_conformal"],
            ),
            "raw_gaussian_var": summarize_conformal_interval(
                y_test=y_all,
                p_test=oof_sp["oof_preds"]["esca_gpboost_betabinomial"],
                lo=alpha_pooled_raw_lo[a_val],
                hi=alpha_pooled_raw_hi[a_val],
                inside_aoa_test=oof_sp["oof_inside_aoa"],
                alpha=a_val,
                label=method_labels["raw_gaussian_var"],
            ),
        }
        for a_val in alpha_grid
    }

    # Evaluate Stage 3 Conformal transfer strictly onto held-out LOCO India without India inside calibration
    india_mask = (df["country"] == "India").to_numpy()
    conformal_loco_india = {}
    if india_mask.any():
        non_india_idx = np.where((~india_mask) & oof_sp["covered"])[0]
        cal_india_oof = _build_leakfree_cal_oof(
            non_india_idx, df.iloc[non_india_idx]["country"].astype(str).to_numpy(), seed_offset=700
        )
        cr_in = fit_and_eval_conformal_methods(
            y_cal=y_all[non_india_idx],
            p_cal=cal_india_oof["p"],
            std_cal=cal_india_oof["std"],
            di_cal=cal_india_oof["di_ratio"],
            y_test=y_all[india_mask],
            p_test=oof_lc["oof_preds"]["esca_gpboost_betabinomial"][india_mask],
            std_test=oof_lc["oof_bb_std"][india_mask],
            di_test=di_ratio_lc[india_mask],
            inside_aoa_test=oof_lc["oof_inside_aoa"][india_mask],
            alpha=0.10,
            aoa_threshold=1.0,
            dur_cal=dur_all[non_india_idx],
            dur_test=dur_all[india_mask],
            cal_groups=df.iloc[non_india_idx]["country"].astype(str).to_numpy(),
        )
        conformal_loco_india = {
            k: v for k, v in cr_in.items() if k not in ("esca_bounds", "all_bounds", "calibrator")
        }

    # Persist OOF predictions & Stage 3 intervals cleanly to Parquet for Stage 4 & manuscript plotting
    oof_out = df[[
        "site_key", "study", "plot_id", "country", "species_canonical", "family",
        "lat_dec", "lon_dec", "duration_months", "n_monitored", "n_alive", "survival_prop",
        "w_meanWD", "is_n_fixing_family", "ana_seed_size", "ana_ad_ht_m",
        "bio01_breadth_pct", "bio12_breadth_pct", "niche_z_bio05", "niche_z_bio12",
        "extreme_p90_heat_exceed", "extreme_p10_dry_exceed", "extreme_p10_cmi_exceed", "spatial_block",
    ]].copy()
    for mname, p_arr in oof_sp["oof_preds"].items():
        oof_out[f"pred_{mname}"] = p_arr
    oof_out["gpboost_bb_std"] = oof_sp["oof_bb_std"]
    oof_out["aoa_di"] = oof_sp["oof_di"]
    oof_out["aoa_di_ratio"] = di_ratio_sp
    oof_out["inside_aoa"] = oof_sp["oof_inside_aoa"]
    oof_out["conformal90_lower"] = esca_lo_full
    oof_out["conformal90_upper"] = esca_hi_full
    for mk in ("raw_gaussian_var", "split_conformal", "gpvar_conformal"):
        oof_out[f"conf90_width_{mk}"] = pooled_hi[mk] - pooled_lo[mk]
    oof_out.to_parquet(ARTIFACTS_DIR / "banin_oof_predictions.parquet", index=False)

    timings["stage3_nested_conformal_s"] = round(time.perf_counter() - t0, 2)
    timings["total_stage2_3_s"] = round(time.perf_counter() - t_total, 2)

    report = {
        "dataset": "Banin et al. (2023) duration_months > 0 enriched cohorts",
        "rows": len(df),
        "data_audit": data_audit,
        "runtime_seconds": timings,
        "semivariogram": semivario,
        "semivariogram_fine_km": semivario_fine,
        "spatial_block_cv": res_spatial,
        "study_group_cv": res_study,
        "loco_country_cv": res_loco,
        "naive_random_cv_leakage_control": res_random,
        "ablation_suite": ablation_results,
        "treeshap_feature_importance": treeshap_importance,
        "multi_seed_stability": {
            "seeds": list(RANDOM_SEEDS),
            "per_seed": seed_briers,
            "brier_mean": round(float(np.mean([m["weighted_brier"] for m in seed_briers])), 5),
            "brier_std": round(float(np.std([m["weighted_brier"] for m in seed_briers])), 5),
            "brier_std_sample_ddof1": round(float(np.std([m["weighted_brier"] for m in seed_briers], ddof=1)), 5),
        },
        "stage3_conformal_spatial_block4": conformal_spatial_block4,
        "stage3_conformal_all_blocks": conformal_all_blocks,
        "stage3_conformal_pooled_5fold": conformal_pooled_5fold,
        "stage3_alpha_frontier_pooled": alpha_frontier_pooled,
        "stage3_conformal_loco_india": conformal_loco_india,
    }
    write_json(ARTIFACTS_DIR / "stage2_3_banin_results.json", report)
    return report


def run_auxiliary_cohort_validation() -> dict[str, Any]:
    """Run within-cohort equal-parity hierarchical benchmarks on ForestInnov, Western Ghats, and Wet Tropics AU."""
    t_aux = time.perf_counter()
    ensure_directories()
    out: dict[str, Any] = {"benchmark_scope": "within_cohort_equal_parity"}

    # 1. ForestInnov Cote d'Ivoire (n=21,608 individual seedlings across 49 plots, 16 spp, binary 1-yr Statut)
    fi = pd.read_parquet(PROCESSED_DIR / "forestinnov_enriched.parquet").reset_index(drop=True)
    fi["species_key"] = fi["species_canonical"].astype(str)
    num_cols = [c for c in ["x_quadrat", "y_quadrat", "banana", "panicum", "cedrela", "cover", "delay",
                            "bio01_q50", "bio12_q50", "bio05_q95", "bio06_q05", "cmi_q05", "cmi_q95"] if c in fi.columns]
    for c in num_cols:
        if fi[c].dtype == object:
            fi[c] = pd.to_numeric(fi[c].astype(str).str.replace(",", ".", regex=False), errors="coerce")
    y_fi = fi["Statut"].astype(int).to_numpy()
    groups_fi = fi["plot"].astype(str).to_numpy()
    gkf = GroupKFold(n_splits=5)

    p_gpb = np.zeros(len(fi))
    p_gpb_collinear = np.zeros(len(fi))
    p_lgb = np.zeros(len(fi))
    p_xgb = np.zeros(len(fi))
    p_lr = np.zeros(len(fi))
    p_lr_ohe = np.zeros(len(fi))
    p_lgb_ohe = np.zeros(len(fi))
    p_xgb_ohe = np.zeros(len(fi))
    col_plot_vars: list[float] = []
    col_species_vars: list[float] = []

    for f_i, (tr, te) in enumerate(gkf.split(fi, y_fi, groups_fi)):
        imp = SimpleImputer(strategy="median")
        xtr = imp.fit_transform(fi.iloc[tr][num_cols].astype(float))
        xte = imp.transform(fi.iloc[te][num_cols].astype(float))

        sc = StandardScaler()
        lr = LogisticRegression(C=1.0, max_iter=1000)
        lr.fit(sc.fit_transform(xtr), y_fi[tr])
        p_lr[te] = lr.predict_proba(sc.transform(xte))[:, 1]

        from lightgbm import LGBMClassifier
        lgb = LGBMClassifier(n_estimators=180, learning_rate=0.04, max_depth=5, random_state=PRIMARY_SEED + f_i, verbose=-1)
        lgb.fit(xtr, y_fi[tr])
        p_lgb[te] = lgb.predict_proba(xte)[:, 1]

        from xgboost import XGBClassifier
        xgb = XGBClassifier(n_estimators=180, learning_rate=0.04, max_depth=5, random_state=PRIMARY_SEED + f_i, eval_metric="logloss", verbosity=0)
        xgb.fit(xtr, y_fi[tr])
        p_xgb[te] = xgb.predict_proba(xte)[:, 1]

        # Symmetric +Species OHE fixed-effect parity controls
        ohe_sp_fi = OneHotEncoder(handle_unknown="ignore", sparse_output=False)
        sptr_o = ohe_sp_fi.fit_transform(fi.iloc[tr][["species_key"]].astype(str))
        spte_o = ohe_sp_fi.transform(fi.iloc[te][["species_key"]].astype(str))
        xtr_ohe = np.hstack([xtr, sptr_o])
        xte_ohe = np.hstack([xte, spte_o])
        sc_ohe = StandardScaler()
        lr_ohe = LogisticRegression(C=1.0, max_iter=1000)
        lr_ohe.fit(sc_ohe.fit_transform(xtr_ohe), y_fi[tr])
        p_lr_ohe[te] = lr_ohe.predict_proba(sc_ohe.transform(xte_ohe))[:, 1]
        lgb_ohe = LGBMClassifier(n_estimators=180, learning_rate=0.04, max_depth=5, random_state=PRIMARY_SEED + f_i, verbose=-1)
        lgb_ohe.fit(xtr_ohe, y_fi[tr])
        p_lgb_ohe[te] = lgb_ohe.predict_proba(xte_ohe)[:, 1]
        xgb_ohe = XGBClassifier(n_estimators=180, learning_rate=0.04, max_depth=5, random_state=PRIMARY_SEED + f_i, eval_metric="logloss", verbosity=0)
        xgb_ohe.fit(xtr_ohe, y_fi[tr])
        p_xgb_ohe[te] = xgb_ohe.predict_proba(xte_ohe)[:, 1]

        # Properly specified transferable species RE under plot-group CV (plot RE is collinear with plot treatments)
        sp_tr = fi.iloc[tr][["species_key"]].astype(str).to_numpy()
        sp_te = fi.iloc[te][["species_key"]].astype(str).to_numpy()
        gp_fi = gpb.GPModel(group_data=sp_tr, likelihood="bernoulli_logit", num_parallel_threads=1, seed=PRIMARY_SEED + f_i)
        bst_fi = gpb.train(
            params={"learning_rate": 0.05, "max_depth": 5, "num_leaves": 24, "min_data_in_leaf": 25, "seed": PRIMARY_SEED + f_i, "deterministic": True, "force_col_wise": True, "num_threads": 1, "verbose": -1},
            train_set=gpb.Dataset(xtr, label=y_fi[tr]),
            gp_model=gp_fi,
            num_boost_round=180,
            verbose_eval=False,
        )
        p_gpb[te] = np.clip(bst_fi.predict(data=xte, group_data_pred=sp_te, pred_latent=False)["response_mean"], 1e-4, 1.0 - 1e-4)

        # Collinear plot + species RE control (demonstrates RE absorption of plot-constant covariates under Plot-Group CV)
        re_tr = fi.iloc[tr][["plot", "species_key"]].astype(str).to_numpy()
        re_te = fi.iloc[te][["plot", "species_key"]].astype(str).to_numpy()
        gp_col = gpb.GPModel(group_data=re_tr, likelihood="bernoulli_logit", num_parallel_threads=1, seed=PRIMARY_SEED + f_i)
        bst_col = gpb.train(
            params={"learning_rate": 0.04, "max_depth": 5, "num_leaves": 24, "min_data_in_leaf": 25, "seed": PRIMARY_SEED + f_i, "deterministic": True, "force_col_wise": True, "num_threads": 1, "verbose": -1},
            train_set=gpb.Dataset(xtr, label=y_fi[tr]),
            gp_model=gp_col,
            num_boost_round=120,
            verbose_eval=False,
        )
        cov_df = gp_col.get_cov_pars()
        col_plot_vars.append(float(cov_df.iloc[0, 0]))
        col_species_vars.append(float(cov_df.iloc[0, 1]))
        p_gpb_collinear[te] = np.clip(bst_col.predict(data=xte, group_data_pred=re_te, pred_latent=False)["response_mean"], 1e-4, 1.0 - 1e-4)

    def _bin_stats(y: np.ndarray, p: np.ndarray) -> dict[str, Any]:
        p = np.clip(p, 1e-4, 1.0 - 1e-4)
        logloss = float(-np.mean(y * np.log(p) + (1 - y) * np.log(1 - p)))
        return {
            "roc_auc": round(float(roc_auc_score(y, p)), 4),
            "brier": round(float(brier_score_loss(y, p)), 5),
            "logloss": round(logloss, 5),
            "ece": round(compute_ece(y, p), 4),
        }

    out["forestinnov_plot_group_cv"] = {
        "rows": len(fi),
        "plots": int(fi["plot"].nunique()),
        "species": int(fi["species_canonical"].nunique()),
        "positive_rate": round(float(y_fi.mean()), 4),
        "collinear_re_variance": {
            "fold0_plot_re_var": round(col_plot_vars[0], 5),
            "mean_plot_re_var": round(float(np.mean(col_plot_vars)), 5),
            "mean_species_re_var": round(float(np.mean(col_species_vars)), 5),
        },
        "logistic_regression": _bin_stats(y_fi, p_lr),
        "xgboost": _bin_stats(y_fi, p_xgb),
        "lightgbm": _bin_stats(y_fi, p_lgb),
        "species_ohe_controls": {
            "logistic_regression_sp_ohe": _bin_stats(y_fi, p_lr_ohe),
            "xgboost_sp_ohe": _bin_stats(y_fi, p_xgb_ohe),
            "lightgbm_sp_ohe": _bin_stats(y_fi, p_lgb_ohe),
        },
        "esca_gpboost_bernoulli_re": _bin_stats(y_fi, p_gpb),
        "esca_gpboost_collinear_plot_re": _bin_stats(y_fi, p_gpb_collinear),
    }

    # 2. Western Ghats (India) Month-12 Cross-Species Generalization from Anamalai Traits + TreeGOER (equal plot OHE parity)
    wg = pd.read_parquet(PROCESSED_DIR / "western_ghats_enriched.parquet")
    wg_total_rows = int(len(wg))
    wg_sub = wg[wg["month12"].notna()].copy().reset_index(drop=True)
    wg_dropped_m12 = wg_total_rows - int(len(wg_sub))
    wg_cols = [c for c in ["Wden_final", "seed_size", "ad_ht", "bio01_q50", "bio05_q95", "bio06_q05", "bio12_q50", "bio15_q50", "cmi_q05", "cmi_q95"] if c in wg_sub.columns]
    y_wg12 = (wg_sub["month12"].astype(float) > 0).astype(int).to_numpy()
    sp_groups = wg_sub["species_canonical"].astype(str).to_numpy()
    gkf_sp = GroupKFold(n_splits=5)
    p_wg_lr = np.zeros(len(wg_sub))
    p_wg_xgb = np.zeros(len(wg_sub))
    p_wg_lgb = np.zeros(len(wg_sub))
    p_wg_gpb = np.zeros(len(wg_sub))
    for f_i, (tr, te) in enumerate(gkf_sp.split(wg_sub, y_wg12, sp_groups)):
        imp = SimpleImputer(strategy="median")
        xtr = imp.fit_transform(wg_sub.iloc[tr][wg_cols].astype(float))
        xte = imp.transform(wg_sub.iloc[te][wg_cols].astype(float))

        ohe_plot = OneHotEncoder(handle_unknown="ignore", sparse_output=False)
        ptr_ohe = ohe_plot.fit_transform(wg_sub.iloc[tr][["plot"]].fillna("UNKNOWN").astype(str))
        pte_ohe = ohe_plot.transform(wg_sub.iloc[te][["plot"]].fillna("UNKNOWN").astype(str))
        xtr_eq = np.hstack([xtr, ptr_ohe])
        xte_eq = np.hstack([xte, pte_ohe])

        sc_wg = StandardScaler()
        lr_wg = LogisticRegression(C=1.0, max_iter=1000)
        lr_wg.fit(sc_wg.fit_transform(xtr_eq), y_wg12[tr])
        p_wg_lr[te] = lr_wg.predict_proba(sc_wg.transform(xte_eq))[:, 1]

        from xgboost import XGBClassifier
        xgb_wg = XGBClassifier(n_estimators=120, learning_rate=0.04, max_depth=4, random_state=PRIMARY_SEED + f_i, eval_metric="logloss", verbosity=0)
        xgb_wg.fit(xtr_eq, y_wg12[tr])
        p_wg_xgb[te] = xgb_wg.predict_proba(xte_eq)[:, 1]

        from lightgbm import LGBMClassifier
        lgb = LGBMClassifier(n_estimators=120, learning_rate=0.04, max_depth=4, random_state=PRIMARY_SEED + f_i, verbose=-1)
        lgb.fit(xtr_eq, y_wg12[tr])
        p_wg_lgb[te] = lgb.predict_proba(xte_eq)[:, 1]

        gp_wg = gpb.GPModel(group_data=wg_sub.iloc[tr][["plot", "species_canonical"]].astype(str).to_numpy(), likelihood="bernoulli_logit", num_parallel_threads=1, seed=PRIMARY_SEED + f_i)
        bst_wg = gpb.train(
            params={"learning_rate": 0.04, "max_depth": 4, "num_leaves": 16, "seed": PRIMARY_SEED + f_i, "deterministic": True, "force_col_wise": True, "num_threads": 1, "verbose": -1},
            train_set=gpb.Dataset(xtr, label=y_wg12[tr]),
            gp_model=gp_wg,
            num_boost_round=100,
            verbose_eval=False,
        )
        p_wg_gpb[te] = np.clip(
            bst_wg.predict(data=xte, group_data_pred=wg_sub.iloc[te][["plot", "species_canonical"]].astype(str).to_numpy(), pred_latent=False)["response_mean"],
            1e-4, 1.0 - 1e-4,
        )
    out["western_ghats_cross_species_12m_cv"] = {
        "rows": len(wg_sub),
        "total_rows_before_month12_filter": wg_total_rows,
        "dropped_missing_month12_rows": wg_dropped_m12,
        "species": int(wg_sub["species_canonical"].nunique()),
        "plots": int(wg_sub["plot"].nunique()),
        "feature_parity": "plot OHE provided to LogReg/XGB/LGBM; plot+species RE in GPBoost",
        "logistic_regression": _bin_stats(y_wg12, p_wg_lr),
        "xgboost": _bin_stats(y_wg12, p_wg_xgb),
        "lightgbm": _bin_stats(y_wg12, p_wg_lgb),
        "esca_gpboost_re": _bin_stats(y_wg12, p_wg_gpb),
    }

    # 3. Charles et al. (2018) Australia Wet Tropics 31-month seedling survival (n=6,657, 48 plots, 25 species)
    ch = pd.read_parquet(PROCESSED_DIR / "charles_2018_enriched.parquet").copy().reset_index(drop=True)
    ch["aspect_north"] = (ch["aspect"].astype(str).str.upper() == "N").astype(float)
    ch_cols = [
        c
        for c in [
            "spac", "div", "slope", "Days of sun", "forest dist",
            "aspect_north", "wood density", "Maximum tree height (m)", "Seed mass",
        ]
        if c in ch.columns
    ]
    # The Dryad file's "Mort. July 13" column matches "Surv.at.july.13" on all 3,706 non-missing rows.
    y_ch = ch["Mort. July 13"].astype(int).to_numpy()
    groups_ch = ch["plot.code"].astype(str).to_numpy()
    p_ch_lr = np.zeros(len(ch))
    p_ch_xgb = np.zeros(len(ch))
    p_ch_lgb = np.zeros(len(ch))
    p_ch_gpb = np.zeros(len(ch))

    for f_i, (tr, te) in enumerate(GroupKFold(n_splits=5).split(ch, y_ch, groups_ch)):
        imp = SimpleImputer(strategy="median")
        xtr = imp.fit_transform(ch.iloc[tr][ch_cols].astype(float))
        xte = imp.transform(ch.iloc[te][ch_cols].astype(float))

        ohe_sp = OneHotEncoder(handle_unknown="ignore", sparse_output=False)
        sptr_ohe = ohe_sp.fit_transform(ch.iloc[tr][["species"]].fillna("UNKNOWN").astype(str))
        spte_ohe = ohe_sp.transform(ch.iloc[te][["species"]].fillna("UNKNOWN").astype(str))
        xtr_eq = np.hstack([xtr, sptr_ohe])
        xte_eq = np.hstack([xte, spte_ohe])

        sc = StandardScaler()
        lr = LogisticRegression(C=1.0, max_iter=1000)
        lr.fit(sc.fit_transform(xtr_eq), y_ch[tr])
        p_ch_lr[te] = lr.predict_proba(sc.transform(xte_eq))[:, 1]

        from lightgbm import LGBMClassifier
        lgb = LGBMClassifier(n_estimators=160, learning_rate=0.04, max_depth=5, random_state=PRIMARY_SEED + f_i, verbose=-1)
        lgb.fit(xtr_eq, y_ch[tr])
        p_ch_lgb[te] = lgb.predict_proba(xte_eq)[:, 1]

        from xgboost import XGBClassifier
        xgb = XGBClassifier(n_estimators=160, learning_rate=0.04, max_depth=5, random_state=PRIMARY_SEED + f_i, eval_metric="logloss", verbosity=0)
        xgb.fit(xtr_eq, y_ch[tr])
        p_ch_xgb[te] = xgb.predict_proba(xte_eq)[:, 1]

        re_tr = ch.iloc[tr][["plot.code", "species"]].astype(str).to_numpy()
        re_te = ch.iloc[te][["plot.code", "species"]].astype(str).to_numpy()
        gp_ch = gpb.GPModel(group_data=re_tr, likelihood="bernoulli_logit", num_parallel_threads=1, seed=PRIMARY_SEED + f_i)
        bst_ch = gpb.train(
            params={"learning_rate": 0.04, "max_depth": 5, "num_leaves": 20, "min_data_in_leaf": 20, "seed": PRIMARY_SEED + f_i, "deterministic": True, "force_col_wise": True, "num_threads": 1, "verbose": -1},
            train_set=gpb.Dataset(xtr, label=y_ch[tr]),
            gp_model=gp_ch,
            num_boost_round=120,
            verbose_eval=False,
        )
        p_ch_gpb[te] = np.clip(bst_ch.predict(data=xte, group_data_pred=re_te, pred_latent=False)["response_mean"], 1e-4, 1.0 - 1e-4)

    out["charles_2018_31m_wet_tropics_plot_cv"] = {
        "rows": len(ch),
        "plots": int(ch["plot.code"].nunique()),
        "species": int(ch["species"].nunique()),
        "metadata_abstract_species_count": 24,
        "species_code_note": "Released raw CSV and trait table contain 25 distinct two-letter species codes (incl. ND, family Lauraceae); source abstract states 24 native species.",
        "location": "Atherton Tableland, Wet Tropics, Queensland, Australia",
        "treegoer_matched_species": 0,
        "feature_parity": "species OHE provided to LogReg/XGB/LGBM; plot.code+species RE in GPBoost",
        "positive_rate": round(float(y_ch.mean()), 4),
        "logistic_regression": _bin_stats(y_ch, p_ch_lr),
        "xgboost": _bin_stats(y_ch, p_ch_xgb),
        "lightgbm": _bin_stats(y_ch, p_ch_lgb),
        "esca_gpboost_bernoulli_re": _bin_stats(y_ch, p_ch_gpb),
    }
    out["runtime_seconds"] = round(time.perf_counter() - t_aux, 2)

    write_json(ARTIFACTS_DIR / "stage2_auxiliary_cohorts.json", out)
    return out


if __name__ == "__main__":
    banin_res = run_stage2_and_3_banin()
    aux_res = run_auxiliary_cohort_validation()
    print(json.dumps({"banin_spatial_models": banin_res["spatial_block_cv"]["models"], "aux": aux_res}, indent=2))
