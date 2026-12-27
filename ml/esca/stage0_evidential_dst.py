"""Stage 0: Trained Evidential Multi-Source Belief Network (Learned DST) for EO Screening."""

from __future__ import annotations

import json
import time
from dataclasses import dataclass
from typing import Any

import numpy as np
import pandas as pd
import torch
import torch.nn as nn
import torch.nn.functional as F
from scipy.optimize import minimize_scalar
from sklearn.impute import SimpleImputer
from sklearn.isotonic import IsotonicRegression
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import (
    balanced_accuracy_score,
    brier_score_loss,
    f1_score,
    log_loss,
    roc_auc_score,
)
from sklearn.model_selection import GroupKFold
from sklearn.neural_network import MLPClassifier
from sklearn.preprocessing import StandardScaler

from ml.esca.config import ARTIFACTS_DIR, PRIMARY_SEED, PROCESSED_DIR, ensure_directories, write_json

try:
    from lightgbm import LGBMClassifier
except ImportError:  # pragma: no cover
    LGBMClassifier = None


CHANNEL_SPECS: dict[str, list[str]] = {
    "osm": [
        "imperviousScore",
        "waterNearby",
        "majorRoadNearby",
        "buildingNearby",
        "industrialNearby",
        "residentialNearby",
    ],
    "eo_stac": [
        "wc_is_builtup",
        "wc_is_water",
        "wc_is_vegetated",
        "wc_is_barren",
        "pc_jrc_occurrence",
        "pc_jrc_seasonality",
        "pc_wc_quality",
    ],
    "soil_uncertainty": [
        "soil_masked_flag",
        "soil_phh2o_mean",
        "soil_clay_mean",
        "soil_sand_mean",
        "soil_soc_mean",
        "soil_cec_mean",
        "soil_bdod_mean",
        "soil_phh2o_iqr90",
        "soil_clay_iqr90",
        "soil_soc_iqr90",
    ],
    "climate_topo": [
        "pc_dem_elev_m",
        "pc_dem_slope_deg",
        "pc_dem_tri_m",
        "pc_dem_tpi_m",
        "clim_ai_fao",
        "clim_temp_diff_c",
        "clim_precip_rel_diff",
    ],
}


def compute_ece(y_true: np.ndarray, y_prob: np.ndarray, n_bins: int = 10) -> float:
    """Expected Calibration Error with equal-width bins on [0, 1]."""
    bins = np.linspace(0.0, 1.0, n_bins + 1)
    ece = 0.0
    n = len(y_true)
    for idx in range(n_bins):
        lo, hi = bins[idx], bins[idx + 1]
        if idx == n_bins - 1:
            mask = (y_prob >= lo) & (y_prob <= hi)
        else:
            mask = (y_prob >= lo) & (y_prob < hi)
        cnt = int(mask.sum())
        if cnt > 0:
            ece += (cnt / n) * abs(float(y_true[mask].mean()) - float(y_prob[mask].mean()))
    return float(ece)


def combine_dempster_pair(
    bpa1: torch.Tensor, bpa2: torch.Tensor, conflict_to_ignorance: bool = False
) -> tuple[torch.Tensor, torch.Tensor]:
    """Combine two 2-class BPAs [m(B), m(P), m(Theta)] via Dempster's Rule or conflict-aware redistribution."""
    m1_b, m1_p, m1_u = bpa1[:, 0], bpa1[:, 1], bpa1[:, 2]
    m2_b, m2_p, m2_u = bpa2[:, 0], bpa2[:, 1], bpa2[:, 2]

    conflict = m1_b * m2_p + m1_p * m2_b
    num_b = m1_b * m2_b + m1_b * m2_u + m1_u * m2_b
    num_p = m1_p * m2_p + m1_p * m2_u + m1_u * m2_p
    num_u = m1_u * m2_u

    if conflict_to_ignorance:
        # Conflict-aware Yager/Dubois-style partial ignorance redistribution (sum stays 1)
        out = torch.stack([num_b, num_p, num_u + conflict], dim=-1)
    else:
        denom = torch.clamp(1.0 - conflict, min=1e-5)
        out = torch.stack([num_b / denom, num_p / denom, num_u / denom], dim=-1)
    out = out / torch.clamp(out.sum(dim=-1, keepdim=True), min=1e-6)
    return out, conflict


class ChannelEvidenceEncoder(nn.Module):
    """Per-modality neural evidence network producing Dirichlet BPAs with zero manual constants."""

    def __init__(self, in_dim: int, hidden_dim: int = 24) -> None:
        super().__init__()
        self.net = nn.Sequential(
            nn.Linear(in_dim, hidden_dim),
            nn.GELU(),
            nn.Dropout(0.10),
            nn.Linear(hidden_dim, 2),
        )

    def forward(self, x: torch.Tensor) -> tuple[torch.Tensor, torch.Tensor]:
        logits = self.net(x)
        # Bounded softplus prevents extreme exponent overflow across discordant channels
        evidence = torch.clamp(F.softplus(logits), max=40.0)
        strength = evidence.sum(dim=-1, keepdim=True) + 2.0
        bpa = torch.cat([evidence / strength, 2.0 / strength], dim=-1)
        return bpa, evidence


class EvidentialNeuralDST(nn.Module):
    """End-to-end trained multi-source Dempster-Shafer belief network across 4 EO/GIS channels."""

    def __init__(self, channel_dims: dict[str, int], hidden_dim: int = 24, conflict_to_ignorance: bool = False) -> None:
        super().__init__()
        self.channel_names = list(channel_dims.keys())
        self.encoders = nn.ModuleDict({
            name: ChannelEvidenceEncoder(dim, hidden_dim=hidden_dim)
            for name, dim in channel_dims.items()
        })
        self.conflict_to_ignorance = conflict_to_ignorance

    def forward(self, x_dict: dict[str, torch.Tensor]) -> dict[str, torch.Tensor]:
        bpas = []
        evidences = []
        for name in self.channel_names:
            bpa_j, ev_j = self.encoders[name](x_dict[name])
            bpas.append(bpa_j)
            evidences.append(ev_j)

        fused = bpas[0]
        cum_non_conflict = torch.ones_like(fused[:, 0])
        for bpa_j in bpas[1:]:
            fused, step_k = combine_dempster_pair(
                fused, bpa_j, conflict_to_ignorance=self.conflict_to_ignorance
            )
            cum_non_conflict = cum_non_conflict * torch.clamp(1.0 - step_k, min=1e-6)

        total_conflict = 1.0 - cum_non_conflict
        # Subjective logic Dirichlet equivalent from fused [m(B), m(P), m(Theta)]
        u = torch.clamp(fused[:, 2], min=1e-4)
        s_eff = 2.0 / u
        alpha_b = fused[:, 0] * s_eff
        alpha_p = fused[:, 1] * s_eff
        # Ensure minimum Dirichlet prior weight >= 1 for valid KL divergence computation
        alpha = torch.stack([alpha_b, alpha_p], dim=-1) + 1.0
        s_alpha = alpha.sum(dim=-1, keepdim=True)
        probs = alpha / s_alpha
        pignistic_p = fused[:, 1] + 0.5 * fused[:, 2]

        return {
            "fused_bpa": fused,
            "alpha": alpha,
            "probs": probs,
            "pignistic_p": pignistic_p,
            "conflict_mass": total_conflict,
            "vacuity": fused[:, 2],
            "belief_p": fused[:, 1],
            "plausibility_p": 1.0 - fused[:, 0],
        }


def evidential_dirichlet_loss(
    alpha: torch.Tensor, target_y: torch.Tensor, kl_weight: float
) -> torch.Tensor:
    """Type-II Maximum Likelihood + Expected MSE Bayes risk + epistemic KL penalty (Sensoy et al. 2018)."""
    y_onehot = F.one_hot(target_y.long(), num_classes=2).float()
    s = alpha.sum(dim=-1, keepdim=True)
    p = alpha / s
    # Expected MSE over Dirichlet posterior
    err = (y_onehot - p) ** 2
    var = p * (1.0 - p) / (s + 1.0)
    mse_loss = torch.sum(err + var, dim=-1).mean()

    # KL penalty only on misleading evidence (zero out evidence on true class)
    alpha_tilde = y_onehot + (1.0 - y_onehot) * alpha
    sum_tilde = alpha_tilde.sum(dim=-1, keepdim=True)
    kl = (
        torch.lgamma(sum_tilde)
        - torch.lgamma(torch.tensor(2.0, device=alpha.device))
        - torch.sum(torch.lgamma(alpha_tilde), dim=-1, keepdim=True)
        + torch.sum(
            (alpha_tilde - 1.0) * (torch.digamma(alpha_tilde) - torch.digamma(sum_tilde)),
            dim=-1,
            keepdim=True,
        )
    ).mean()
    return mse_loss + kl_weight * kl


@dataclass
class ChannelScalerPack:
    imputers: dict[str, SimpleImputer]
    scalers: dict[str, StandardScaler]
    dims: dict[str, int]


def prepare_channel_tensors(
    df: pd.DataFrame,
    fit_idx: np.ndarray,
    eval_idx: np.ndarray,
    channel_specs: dict[str, list[str]] | None = None,
    include_missing_flags: bool = True,
    no_missing_flag_channels: set[str] | None = None,
) -> tuple[dict[str, np.ndarray], dict[str, np.ndarray], ChannelScalerPack]:
    """Fit imputers + scalers strictly on training indices; optionally append per-column missingness flags."""
    specs = channel_specs or CHANNEL_SPECS
    skip_miss = no_missing_flag_channels or set()
    imputers: dict[str, SimpleImputer] = {}
    scalers: dict[str, StandardScaler] = {}
    dims: dict[str, int] = {}
    x_tr: dict[str, np.ndarray] = {}
    x_ev: dict[str, np.ndarray] = {}

    for ch, cols in specs.items():
        avail_cols = [c for c in cols if c in df.columns]
        raw_tr = df.iloc[fit_idx][avail_cols].astype(float).to_numpy()
        raw_ev = df.iloc[eval_idx][avail_cols].astype(float).to_numpy()

        imp = SimpleImputer(strategy="median", keep_empty_features=True)
        imp.fit(raw_tr)
        tr_imp = imp.transform(raw_tr)
        ev_imp = imp.transform(raw_ev)

        sc = StandardScaler()
        tr_sc = sc.fit_transform(tr_imp)
        ev_sc = sc.transform(ev_imp)

        if include_missing_flags and ch not in skip_miss:
            miss_tr = np.isnan(raw_tr).astype(np.float32)
            miss_ev = np.isnan(raw_ev).astype(np.float32)
            tr_full = np.hstack([tr_sc, miss_tr]).astype(np.float32)
            ev_full = np.hstack([ev_sc, miss_ev]).astype(np.float32)
        else:
            tr_full = tr_sc.astype(np.float32)
            ev_full = ev_sc.astype(np.float32)

        imputers[ch] = imp
        scalers[ch] = sc
        dims[ch] = tr_full.shape[1]
        x_tr[ch] = tr_full
        x_ev[ch] = ev_full

    return x_tr, x_ev, ChannelScalerPack(imputers=imputers, scalers=scalers, dims=dims)


def train_evidential_dst_fold(
    x_tr: dict[str, np.ndarray],
    y_tr: np.ndarray,
    x_val: dict[str, np.ndarray],
    channel_dims: dict[str, int],
    seed: int = PRIMARY_SEED,
    epochs: int = 80,
    lr: float = 2e-3,
    conflict_to_ignorance: bool = False,
) -> tuple[EvidentialNeuralDST, dict[str, np.ndarray]]:
    """Train EvidentialNeuralDST on one fold and return held-out predictions & uncertainty."""
    torch.manual_seed(seed)
    np.random.seed(seed)

    model = EvidentialNeuralDST(channel_dims, hidden_dim=24, conflict_to_ignorance=conflict_to_ignorance)
    opt = torch.optim.AdamW(model.parameters(), lr=lr, weight_decay=1e-4)

    n = len(y_tr)
    t_x_tr = {k: torch.from_numpy(v) for k, v in x_tr.items()}
    t_y_tr = torch.from_numpy(y_tr.astype(np.int64))
    batch_size = min(512, max(64, n // 12))

    model.train()
    for ep in range(epochs):
        perm = np.random.permutation(n)
        kl_w = min(1.0, (ep + 1) / 30.0) * 0.25
        for start in range(0, n, batch_size):
            bidx = torch.from_numpy(perm[start : start + batch_size])
            xb = {k: v[bidx] for k, v in t_x_tr.items()}
            yb = t_y_tr[bidx]
            opt.zero_grad()
            out = model(xb)
            loss = evidential_dirichlet_loss(out["alpha"], yb, kl_weight=kl_w)
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), 2.0)
            opt.step()

    model.eval()
    with torch.no_grad():
        t_x_val = {k: torch.from_numpy(v) for k, v in x_val.items()}
        val_out = model(t_x_val)
    preds = {k: v.cpu().numpy() for k, v in val_out.items()}
    return model, preds


def fixed_vote_reference_baseline(df: pd.DataFrame) -> np.ndarray:
    """Historical fixed-weight voting reference (0.75 OSM, 0.85 ESA, 0.90 JRC) retained strictly as an ablation baseline."""
    osm_vote = np.where(
        (df["buildingNearby"] > 0)
        | (df["waterNearby"] > 0)
        | (df["majorRoadNearby"] > 0)
        | (df["imperviousScore"] >= 0.5),
        0.0,
        1.0,
    )
    wc = df["pc_wc_class"].fillna(-1).to_numpy()
    esa_vote = np.where(wc == -1, 0.5, np.where(np.isin(wc, [50, 80]), 0.0, 1.0))
    jrc = df["pc_jrc_occurrence"].fillna(0).to_numpy()
    jrc_vote = np.where(jrc >= 50, 0.0, 1.0)
    w_sum = 0.75 + np.where(wc != -1, 0.85, 0.0) + 0.90
    weighted_p = (0.75 * osm_vote + np.where(wc != -1, 0.85 * esa_vote, 0.0) + 0.90 * jrc_vote) / w_sum
    return weighted_p


def _compute_soil_mask_audit(df: pd.DataFrame) -> dict[str, Any]:
    """Summarize exact SoilGrids v2.0 built-up masking prevalence across surfaces and target classes."""
    mf = df["soil_masked_flag"].astype(float)
    by_surface = {
        str(k): {
            "count": int(len(g)),
            "masked_count": int(g["soil_masked_flag"].sum()),
            "masked_pct": round(float(g["soil_masked_flag"].mean() * 100.0), 2),
        }
        for k, g in df.groupby("surfaceType")
    }
    by_osm_label = {
        str(int(k)): {
            "count": int(len(g)),
            "masked_count": int(g["soil_masked_flag"].sum()),
            "masked_pct": round(float(g["soil_masked_flag"].mean() * 100.0), 2),
        }
        for k, g in df.groupby("plantableLabel")
    }
    by_eo_label = {
        str(int(k)): {
            "count": int(len(g)),
            "masked_count": int(g["soil_masked_flag"].sum()),
            "masked_pct": round(float(g["soil_masked_flag"].mean() * 100.0), 2),
        }
        for k, g in df.groupby("eo_independent_label")
    }
    return {
        "total_rows": int(len(df)),
        "masked_count": int(mf.sum()),
        "masked_pct": round(float(mf.mean() * 100.0), 2),
        "by_surface_type": by_surface,
        "by_osm_plantable_label": by_osm_label,
        "by_eo_independent_label": by_eo_label,
    }


def _run_independent_eo_eval(
    sub_df: pd.DataFrame,
    gkf: GroupKFold,
    channel_specs: dict[str, list[str]],
    no_missing_flag_channels: set[str] | None = None,
) -> dict[str, Any]:
    """Run non-circular 4-fold city-box GroupKFold predicting ESA WorldCover+JRC truth."""
    y_sub_eo = sub_df["eo_independent_label"].astype(int).to_numpy()
    disagree_sub = sub_df["osm_eo_disagreement"].astype(int).to_numpy()
    sub_groups = sub_df["region_name"].astype(str).to_numpy()
    oof_dst = np.zeros(len(sub_df))
    oof_k = np.zeros(len(sub_df))
    oof_u = np.zeros(len(sub_df))
    oof_nc = np.zeros(len(sub_df))
    oof_mlp = np.zeros(len(sub_df))
    oof_lgbm = np.zeros(len(sub_df))
    for fold, (tr_idx, te_idx) in enumerate(gkf.split(sub_df, y_sub_eo, sub_groups)):
        ch_tr, ch_te, pack_f = prepare_channel_tensors(
            sub_df,
            tr_idx,
            te_idx,
            channel_specs=channel_specs,
            no_missing_flag_channels=no_missing_flag_channels,
        )
        _, pred_f = train_evidential_dst_fold(
            ch_tr, y_sub_eo[tr_idx], ch_te, pack_f.dims, seed=PRIMARY_SEED + fold, epochs=70
        )
        oof_dst[te_idx] = pred_f["pignistic_p"]
        oof_k[te_idx] = pred_f["conflict_mass"]
        oof_u[te_idx] = pred_f["vacuity"]
        bel_b = 1.0 - pred_f["plausibility_p"]
        bel_p = pred_f["belief_p"]
        oof_nc[te_idx] = 1.0 - np.maximum(bel_b, bel_p)
        x_tr_cat = np.hstack([ch_tr[k] for k in channel_specs])
        x_te_cat = np.hstack([ch_te[k] for k in channel_specs])
        mlp_f = MLPClassifier(hidden_layer_sizes=(64, 32), max_iter=800, random_state=PRIMARY_SEED + fold)
        mlp_f.fit(x_tr_cat, y_sub_eo[tr_idx])
        oof_mlp[te_idx] = mlp_f.predict_proba(x_te_cat)[:, 1]
        if LGBMClassifier is not None:
            clf_f = LGBMClassifier(n_estimators=200, learning_rate=0.05, random_state=PRIMARY_SEED + fold, verbose=-1)
            clf_f.fit(x_tr_cat, y_sub_eo[tr_idx])
            oof_lgbm[te_idx] = clf_f.predict_proba(x_te_cat)[:, 1]

    def _m(y_t: np.ndarray, p_v: np.ndarray) -> dict[str, Any]:
        pred = (p_v >= 0.5).astype(int)
        fp = int(((y_t == 0) & (pred == 1)).sum())
        tn = int(((y_t == 0) & (pred == 0)).sum())
        return {
            "macro_f1": round(float(f1_score(y_t, pred, average="macro")), 4),
            "balanced_acc": round(float(balanced_accuracy_score(y_t, pred)), 4),
            "hazard_fpr": round(float(fp / max(1, fp + tn)), 4),
            "roc_auc": round(float(roc_auc_score(y_t, p_v)), 4),
            "brier": round(float(brier_score_loss(y_t, np.clip(p_v, 0.0, 1.0))), 4),
            "ece": round(float(compute_ece(y_t, np.clip(p_v, 0.0, 1.0))), 4),
        }

    disagreement: dict[str, Any] = {}
    if len(np.unique(disagree_sub)) > 1:
        ci = oof_k + (1.0 - oof_k) * oof_u
        disagreement = {
            "disagreement_count": int(disagree_sub.sum()),
            "total_comparable": int(len(sub_df)),
            "auroc_dst_conflict_K": round(float(roc_auc_score(disagree_sub, oof_k)), 4),
            "auroc_dst_vacuity_Theta": round(float(roc_auc_score(disagree_sub, oof_u)), 4),
            "auroc_dst_conflict_ignorance": round(float(roc_auc_score(disagree_sub, ci)), 4),
            "auroc_dst_non_commitment": round(float(roc_auc_score(disagree_sub, oof_nc)), 4),
            "auroc_mlp_entropy_proxy": round(
                float(roc_auc_score(disagree_sub, 1.0 - np.abs(2.0 * oof_mlp - 1.0))), 4
            ),
            "auroc_lgbm_entropy_proxy": round(
                float(roc_auc_score(disagree_sub, 1.0 - np.abs(2.0 * oof_lgbm - 1.0))), 4
            ),
        }
    return {
        "mlp": _m(y_sub_eo, oof_mlp),
        "lgbm": _m(y_sub_eo, oof_lgbm),
        "dst": _m(y_sub_eo, oof_dst),
        "disagreement": disagreement,
        "oof_dst": oof_dst,
        "oof_k": oof_k,
        "oof_u": oof_u,
        "oof_nc": oof_nc,
    }


def run_stage0_benchmark() -> dict[str, Any]:
    """Evaluate Stage 0 on 12-city geographic GroupKFold across Panels A, B, and C (mask-free sensitivity)."""
    t0 = time.perf_counter()
    ensure_directories()
    df = pd.read_parquet(PROCESSED_DIR / "stage0_eo_plantability.parquet").reset_index(drop=True)
    soil_mask_audit = _compute_soil_mask_audit(df)

    # Filter comparable subset where Sentinel WorldCover+JRC gives clear ground surface class (0 or 1)
    # Also retain all 9,935 rows for multi-sensor fusion & disagreement localization checks
    groups = df["region_name"].astype(str).to_numpy()
    gkf = GroupKFold(n_splits=4)

    # Task A: Cross-modal multi-source fusion (excluding direct target indicator columns)
    y_osm = df["plantableLabel"].astype(int).to_numpy()
    oof_dst_p = np.zeros(len(df))
    oof_dst_k = np.zeros(len(df))
    oof_dst_u = np.zeros(len(df))
    oof_dst_noncommit = np.zeros(len(df))
    oof_dst_red_p = np.zeros(len(df))
    oof_dst_red_k = np.zeros(len(df))
    oof_mlp_p = np.zeros(len(df))
    oof_eo_only_p = np.zeros(len(df))
    oof_lgbm_p = np.zeros(len(df))

    for fold, (tr_idx, te_idx) in enumerate(gkf.split(df, y_osm, groups)):
        x_tr, x_te, pack = prepare_channel_tensors(df, tr_idx, te_idx)

        # Learned Evidential Neural DST (4 channels)
        _, dst_preds = train_evidential_dst_fold(
            x_tr, y_osm[tr_idx], x_te, pack.dims, seed=PRIMARY_SEED + fold, epochs=70, conflict_to_ignorance=False
        )
        oof_dst_p[te_idx] = dst_preds["pignistic_p"]
        oof_dst_k[te_idx] = dst_preds["conflict_mass"]
        oof_dst_u[te_idx] = dst_preds["vacuity"]
        bel_b = 1.0 - dst_preds["plausibility_p"]
        bel_p = dst_preds["belief_p"]
        # Parameter-free Subjective Logic non-commitment mass: 1 - max(Bel(B), Bel(P))
        oof_dst_noncommit[te_idx] = 1.0 - np.maximum(bel_b, bel_p)

        # Conflict-redistribution ablation variant
        _, dst_red = train_evidential_dst_fold(
            x_tr, y_osm[tr_idx], x_te, pack.dims, seed=PRIMARY_SEED + fold, epochs=70, conflict_to_ignorance=True
        )
        oof_dst_red_p[te_idx] = dst_red["pignistic_p"]
        oof_dst_red_k[te_idx] = dst_red["conflict_mass"]

        # Early-Concatenation MLP baseline (same standardized multi-channel input)
        all_tr = np.hstack([x_tr[k] for k in CHANNEL_SPECS])
        all_te = np.hstack([x_te[k] for k in CHANNEL_SPECS])
        mlp = MLPClassifier(hidden_layer_sizes=(64, 32), max_iter=800, random_state=PRIMARY_SEED + fold)
        mlp.fit(all_tr, y_osm[tr_idx])
        oof_mlp_p[te_idx] = mlp.predict_proba(all_te)[:, 1]

        # EO + Soil + Climate Only (no OSM vector input) -> proves physical cross-sensor predictability!
        eo_tr = np.hstack([x_tr[k] for k in ("eo_stac", "soil_uncertainty", "climate_topo")])
        eo_te = np.hstack([x_te[k] for k in ("eo_stac", "soil_uncertainty", "climate_topo")])
        if LGBMClassifier is not None:
            eo_clf = LGBMClassifier(n_estimators=200, learning_rate=0.05, random_state=PRIMARY_SEED + fold, verbose=-1)
            eo_clf.fit(eo_tr, y_osm[tr_idx])
            oof_eo_only_p[te_idx] = eo_clf.predict_proba(eo_te)[:, 1]

            all_lgbm = LGBMClassifier(n_estimators=200, learning_rate=0.05, random_state=PRIMARY_SEED + fold, verbose=-1)
            all_lgbm.fit(all_tr, y_osm[tr_idx])
            oof_lgbm_p[te_idx] = all_lgbm.predict_proba(all_te)[:, 1]

    # Disagreement detection audit: how well do conflict mass K, vacuity u, and MLP entropy 1-|2p-1| flag OSM!=WorldCover?
    mask_comp = (df["osm_eo_disagreement"] != -1).to_numpy()
    disagree_y = df.loc[mask_comp, "osm_eo_disagreement"].astype(int).to_numpy()

    def _cls_metrics(y_true: np.ndarray, p: np.ndarray) -> dict[str, Any]:
        pred = (p >= 0.5).astype(int)
        fp = int(((y_true == 0) & (pred == 1)).sum())
        tn = int(((y_true == 0) & (pred == 0)).sum())
        fpr = fp / max(1, fp + tn)
        return {
            "macro_f1": round(float(f1_score(y_true, pred, average="macro")), 4),
            "balanced_acc": round(float(balanced_accuracy_score(y_true, pred)), 4),
            "hazard_fpr": round(float(fpr), 4),
            "roc_auc": round(float(roc_auc_score(y_true, p)), 4),
            "brier": round(float(brier_score_loss(y_true, np.clip(p, 0.0, 1.0))), 4),
            "ece": round(float(compute_ece(y_true, np.clip(p, 0.0, 1.0))), 4),
        }

    # Physical EO ground-truth check (comparing OSM + Fixed-Vote Reference + Soil/Topo EO vs Independent WorldCover+JRC Truth)
    y_eo_truth = df.loc[mask_comp, "eo_independent_label"].astype(int).to_numpy()
    fixed_vote_p = fixed_vote_reference_baseline(df)
    osm_raw_p = df.loc[mask_comp, "plantableLabel"].astype(float).to_numpy()

    disagreement_auroc = {}
    if len(np.unique(disagree_y)) > 1:
        # MLP binary uncertainty: normalized entropy / margin closeness 1 - |2p-1|
        mlp_unc = 1.0 - np.abs(2.0 * oof_mlp_p[mask_comp] - 1.0)
        lgbm_unc = 1.0 - np.abs(2.0 * oof_lgbm_p[mask_comp] - 1.0)
        dst_k_comp = oof_dst_k[mask_comp]
        dst_u_comp = oof_dst_u[mask_comp]
        dst_nc_comp = oof_dst_noncommit[mask_comp]
        # Exact zero-hyperparameter Dempster-Shafer epistemic axioms (no post-hoc tuning or test max scaling):
        # (1) Shafer total conflict/ignorance mass: K + (1 - K) * m(Theta)
        # (2) Subjective Logic non-commitment uncertainty: 1 - max(Bel(B), Bel(P)) = m(Theta) + min(Bel(B), Bel(P))
        dst_conflict_ignorance = dst_k_comp + (1.0 - dst_k_comp) * dst_u_comp
        disagreement_auroc = {
            "disagreement_count": int(disagree_y.sum()),
            "total_comparable": int(mask_comp.sum()),
            "auroc_dst_conflict_K": round(float(roc_auc_score(disagree_y, dst_k_comp)), 4),
            "auroc_dst_vacuity_Theta": round(float(roc_auc_score(disagree_y, dst_u_comp)), 4),
            "auroc_dst_conflict_ignorance": round(float(roc_auc_score(disagree_y, dst_conflict_ignorance)), 4),
            "auroc_dst_non_commitment": round(float(roc_auc_score(disagree_y, dst_nc_comp)), 4),
            "auroc_mlp_entropy_proxy": round(float(roc_auc_score(disagree_y, mlp_unc)), 4),
            "auroc_lgbm_entropy_proxy": round(float(roc_auc_score(disagree_y, lgbm_unc)), 4),
        }

    # Panel B (3-ch with SoilGrids masks), Panel C1 (strict mask-free 3-ch), and Panel C2 (2-ch OSM + Climate/DEM only)
    sub_df = df.loc[mask_comp].reset_index(drop=True)
    noncircular_specs = {k: CHANNEL_SPECS[k] for k in ("osm", "soil_uncertainty", "climate_topo")}
    panel_b = _run_independent_eo_eval(sub_df, gkf, noncircular_specs)

    nomask_soil_cols = [c for c in CHANNEL_SPECS["soil_uncertainty"] if c != "soil_masked_flag"]
    maskfree_specs = {
        "osm": CHANNEL_SPECS["osm"],
        "soil_uncertainty": nomask_soil_cols,
        "climate_topo": CHANNEL_SPECS["climate_topo"],
    }
    panel_c_3ch = _run_independent_eo_eval(
        sub_df, gkf, maskfree_specs, no_missing_flag_channels={"soil_uncertainty"}
    )

    two_ch_specs = {
        "osm": CHANNEL_SPECS["osm"],
        "climate_topo": CHANNEL_SPECS["climate_topo"],
    }
    panel_c_2ch = _run_independent_eo_eval(sub_df, gkf, two_ch_specs)

    # Nested-city post-hoc calibration controls on LightGBM (Panel B & Panel C1)
    calibrated_lgbm_baselines: dict[str, Any] = {}
    if LGBMClassifier is not None:
        y_sub_eo = sub_df["eo_independent_label"].astype(int).to_numpy()
        sub_groups = sub_df["region_name"].astype(str).to_numpy()
        for cal_key, cal_specs, cal_nomask in (
            ("panel_b_3ch_with_masks", noncircular_specs, set()),
            ("panel_c1_3ch_mask_free", maskfree_specs, {"soil_uncertainty"}),
        ):
            oof_temp = np.zeros(len(sub_df))
            oof_platt = np.zeros(len(sub_df))
            oof_iso = np.zeros(len(sub_df))
            for fold, (tr_idx, te_idx) in enumerate(gkf.split(sub_df, y_sub_eo, sub_groups)):
                ch_tr_c, ch_te_c, _ = prepare_channel_tensors(
                    sub_df, tr_idx, te_idx, channel_specs=cal_specs, no_missing_flag_channels=cal_nomask
                )
                xtr_c = np.hstack([ch_tr_c[k] for k in cal_specs])
                xte_c = np.hstack([ch_te_c[k] for k in cal_specs])
                inner_tr, inner_cal = next(GroupKFold(n_splits=3).split(xtr_c, y_sub_eo[tr_idx], sub_groups[tr_idx]))
                clf_in = LGBMClassifier(n_estimators=200, learning_rate=0.05, random_state=PRIMARY_SEED + fold, verbose=-1)
                clf_in.fit(xtr_c[inner_tr], y_sub_eo[tr_idx][inner_tr])
                p_in = np.clip(clf_in.predict_proba(xtr_c[inner_cal])[:, 1], 1e-6, 1.0 - 1e-6)
                l_in = np.log(p_in / (1.0 - p_in))
                y_in = y_sub_eo[tr_idx][inner_cal]
                res_t = minimize_scalar(
                    lambda t: log_loss(y_in, 1.0 / (1.0 + np.exp(-l_in / t))),
                    bounds=(0.2, 10.0),
                    method="bounded",
                )
                t_opt = float(res_t.x)
                platt_clf = LogisticRegression(C=100.0, max_iter=1000).fit(l_in.reshape(-1, 1), y_in)
                iso_reg = IsotonicRegression(out_of_bounds="clip").fit(p_in, y_in)

                clf_full = LGBMClassifier(n_estimators=200, learning_rate=0.05, random_state=PRIMARY_SEED + fold, verbose=-1)
                clf_full.fit(xtr_c, y_sub_eo[tr_idx])
                p_te_c = np.clip(clf_full.predict_proba(xte_c)[:, 1], 1e-6, 1.0 - 1e-6)
                l_te_c = np.log(p_te_c / (1.0 - p_te_c))
                oof_temp[te_idx] = 1.0 / (1.0 + np.exp(-l_te_c / t_opt))
                oof_platt[te_idx] = platt_clf.predict_proba(l_te_c.reshape(-1, 1))[:, 1]
                oof_iso[te_idx] = iso_reg.predict(p_te_c)
            calibrated_lgbm_baselines[cal_key] = {
                "temp_scaled": _cls_metrics(y_sub_eo, oof_temp),
                "platt": _cls_metrics(y_sub_eo, oof_platt),
                "isotonic": _cls_metrics(y_sub_eo, oof_iso),
            }

    elapsed_s = round(time.perf_counter() - t0, 2)
    report = {
        "dataset": "ml/esca/processed/stage0_eo_plantability.parquet",
        "rows": len(df),
        "runtime_seconds": elapsed_s,
        "cv_protocol": "4-Fold Spatial Box GroupKFold across 12 Indian cities (no city leaks across train/test)",
        "soilgrids_mask_audit": soil_mask_audit,
        "calibrated_lgbm_baselines": calibrated_lgbm_baselines,
        "box_cv_osm_fusion_models": {
            "description": "Panel A: 4-channel consistency sanity check against OSM plantableLabel target (plus EO conflict extraction)",
            "fixed_vote_reference_075_085_090": _cls_metrics(y_osm, fixed_vote_p),
            "physical_eo_soil_climate_only_lgbm": _cls_metrics(y_osm, oof_eo_only_p),
            "early_concat_mlp": _cls_metrics(y_osm, oof_mlp_p),
            "early_concat_lgbm": _cls_metrics(y_osm, oof_lgbm_p),
            "evidential_neural_dst_dempster": _cls_metrics(y_osm, oof_dst_p),
            "evidential_neural_dst_conflict_to_ignorance": _cls_metrics(y_osm, oof_dst_red_p),
        },
        "independent_10m_worldcover_truth_benchmark": {
            "description": "Panel B: Predicting independent ESA WorldCover 10m + JRC GSW 30m physical plantability using ONLY OSM + SoilGrids + Climate/DEM (excluding WorldCover/JRC inputs)",
            "comparable_rows": int(mask_comp.sum()),
            "raw_osm_tag_agreement": _cls_metrics(y_eo_truth, osm_raw_p),
            "mlp_osm_soil_climate": panel_b["mlp"],
            "lgbm_osm_soil_climate": panel_b["lgbm"],
            "evidential_neural_dst_3channel": panel_b["dst"],
            "disagreement_localization_3channel": panel_b["disagreement"],
        },
        "mask_free_soilgrids_sensitivity": {
            "description": "Panel C: Strict SoilGrids mask-free sensitivity (C1 drops soil_masked_flag and all SoilGrids NaN indicators; C2 drops SoilGrids entirely)",
            "comparable_rows": int(mask_comp.sum()),
            "c1_3ch_no_soil_masks": {
                "mlp_mask_free_3ch": panel_c_3ch["mlp"],
                "lgbm_mask_free_3ch": panel_c_3ch["lgbm"],
                "evidential_neural_dst_mask_free_3ch": panel_c_3ch["dst"],
                "disagreement_localization_mask_free_3ch": panel_c_3ch["disagreement"],
            },
            "c2_2ch_osm_climate_only": {
                "mlp_2ch": panel_c_2ch["mlp"],
                "lgbm_2ch": panel_c_2ch["lgbm"],
                "evidential_neural_dst_2ch": panel_c_2ch["dst"],
                "disagreement_localization_2ch": panel_c_2ch["disagreement"],
            },
        },
        "cross_sensor_disagreement_localization": disagreement_auroc,
    }

    # Save out-of-fold predictions for plotting Reliability + Conflict-Error curves
    oof_df = pd.DataFrame({
        "region_name": df["region_name"],
        "plantableLabel": y_osm,
        "eo_independent_label": df["eo_independent_label"],
        "osm_eo_disagreement": df["osm_eo_disagreement"],
        "dst_pignistic_p": oof_dst_p,
        "dst_conflict_k": oof_dst_k,
        "dst_vacuity_u": oof_dst_u,
        "dst_non_commitment": oof_dst_noncommit,
        "mlp_p": oof_mlp_p,
        "lgbm_p": oof_lgbm_p,
        "eo_only_lgbm_p": oof_eo_only_p,
        "fixed_vote_reference_p": fixed_vote_p,
    })
    oof_df.to_parquet(ARTIFACTS_DIR / "stage0_oof_predictions.parquet", index=False)
    write_json(ARTIFACTS_DIR / "stage0_evidential_dst_results.json", report)
    return report


if __name__ == "__main__":
    res = run_stage0_benchmark()
    print(json.dumps(res, indent=2))
