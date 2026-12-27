"""Train and export clean production ESCA-Restore artifacts (Stage 0 DST, GPBoost, AOA, Conformal & TreeGOER DB)."""

from __future__ import annotations

import json
import pickle
from pathlib import Path
from typing import Any

import gpboost as gpb
import numpy as np
import pandas as pd
import shap
import torch
from lightgbm import LGBMRegressor
from sklearn.impute import SimpleImputer
from sklearn.preprocessing import OneHotEncoder

from ml.esca.config import ARTIFACTS_DIR, PRIMARY_SEED, PROCESSED_DIR, compute_sha256, ensure_directories, write_json
from ml.esca.stage0_evidential_dst import (
    CHANNEL_SPECS,
    EvidentialNeuralDST,
    prepare_channel_tensors,
    train_evidential_dst_fold,
)
from ml.esca.stage2_survival_models import (
    CATEGORICAL_COLS,
    NUMERIC_FEATURE_GROUPS,
    STRESS_TAIL_FEATURES,
    clean_species_re_series,
)
from ml.esca.stage3_aoa_conformal import fit_aoa, fit_esca_conformal_calibrator

RUNTIME_DIR = ARTIFACTS_DIR / "runtime"


def export_runtime_artifacts() -> dict[str, Any]:
    """Fit full-dataset deployable ESCA-Restore models after CV benchmarks complete and store SHA-256 verified runtime artifacts."""
    ensure_directories()
    RUNTIME_DIR.mkdir(parents=True, exist_ok=True)

    # 1. Non-circular Stage 0 Evidential Neural DST on independent WorldCover+JRC physical truth
    df0_raw = pd.read_parquet(PROCESSED_DIR / "stage0_eo_plantability.parquet").reset_index(drop=True)
    df0 = df0_raw[df0_raw["osm_eo_disagreement"] != -1].reset_index(drop=True)
    noncircular_specs = {k: CHANNEL_SPECS[k] for k in ("osm", "soil_uncertainty", "climate_topo")}
    idx_all0 = np.arange(len(df0))
    x0_tr, _, pack0 = prepare_channel_tensors(df0, idx_all0, idx_all0, channel_specs=noncircular_specs)
    y0 = df0["eo_independent_label"].astype(int).to_numpy()
    dst_model, _ = train_evidential_dst_fold(
        x0_tr, y0, x0_tr, pack0.dims, seed=PRIMARY_SEED, epochs=70, conflict_to_ignorance=False
    )
    torch.save({
        "state_dict": dst_model.state_dict(),
        "channel_dims": pack0.dims,
        "channel_specs": noncircular_specs,
    }, RUNTIME_DIR / "stage0_dst_model.pt")
    with (RUNTIME_DIR / "stage0_preprocessors.pkl").open("wb") as f:
        pickle.dump(pack0, f)

    # 2. Banin Full-Cohort ESCA-GPBoost Beta-Binomial + Preprocessing + SHAP AOA + Conformal Bounds from OOF CV
    df = pd.read_parquet(PROCESSED_DIR / "banin_enriched_cohorts.parquet").reset_index(drop=True)
    st23 = json.loads((ARTIFACTS_DIR / "stage2_3_banin_results.json").read_text(encoding="utf-8"))
    oof_banin = pd.read_parquet(ARTIFACTS_DIR / "banin_oof_predictions.parquet")

    include_groups = ("exposure", "management", "climate", "topo_soil", "traits", "treegoer_margins")
    num_cols: list[str] = []
    for grp in include_groups:
        for col in NUMERIC_FEATURE_GROUPS.get(grp, []):
            if col in df.columns:
                num_cols.append(col)

    raw_num = df[num_cols].astype(float).to_numpy()
    imp = SimpleImputer(strategy="median", keep_empty_features=True)
    x_num = imp.fit_transform(raw_num)
    miss_cols = [idx for idx, c in enumerate(num_cols) if np.isnan(raw_num[:, idx]).any()]
    feat_names = list(num_cols)
    if miss_cols:
        miss_flags = np.isnan(raw_num[:, miss_cols]).astype(float)
        x_num = np.hstack([x_num, miss_flags])
        feat_names.extend([f"isna_{num_cols[idx]}" for idx in miss_cols])

    avail_cats = [c for c in CATEGORICAL_COLS if c in df.columns]
    ohe = OneHotEncoder(handle_unknown="ignore", sparse_output=False)
    x_cat = ohe.fit_transform(df[avail_cats].fillna("UNKNOWN").astype(str))
    feat_names.extend(list(ohe.get_feature_names_out(avail_cats)))
    x_full = np.hstack([x_num, x_cat]).astype(np.float64)
    mono = [-1 if name in STRESS_TAIL_FEATURES else 0 for name in feat_names]

    y = df["survival_prop"].to_numpy(dtype=float)
    y_bb = np.clip(y, 0.02, 0.98)
    trials_bb = np.clip(np.round(df["n_monitored"].to_numpy(dtype=float)), 1.0, 25.0)
    lat = df["lat_dec"].to_numpy(dtype=float)
    lon = df["lon_dec"].to_numpy(dtype=float)
    ref_lat, ref_lon = float(np.mean(lat)), float(np.mean(lon))
    sp_clean = clean_species_re_series(df)
    re_arr = np.column_stack([df["study"].astype(str).to_numpy(), sp_clean.to_numpy()])

    gp_phi = gpb.GPModel(
        group_data=re_arr,
        likelihood="beta_binomial",
        weights=trials_bb,
        seed=PRIMARY_SEED,
    )
    gp_phi.set_optim_params(params={"optimizer_cov": "nelder_mead", "maxit": 40, "delta_rel_conv": 1e-3})
    gp_phi.fit(y=y_bb, X=np.ones((len(y_bb), 1)))
    phi_hat = float(gp_phi.get_aux_pars().iloc[0, 0])

    gp_full = gpb.GPModel(
        group_data=re_arr,
        likelihood="beta_binomial",
        weights=trials_bb,
        seed=PRIMARY_SEED,
    )
    gp_full.set_optim_params(params={
        "optimizer_cov": "nelder_mead",
        "init_aux_pars": [phi_hat],
        "estimate_aux_pars": False,
        "maxit": 35,
        "delta_rel_conv": 1e-3,
    })
    bst_full = gpb.train(
        params={
            "learning_rate": 0.04,
            "max_depth": 5,
            "num_leaves": 24,
            "min_data_in_leaf": 20,
            "lambda_l2": 3.0,
            "feature_fraction": 0.85,
            "monotone_constraints": mono,
            "seed": PRIMARY_SEED,
            "verbose": -1,
        },
        train_set=gpb.Dataset(x_full, label=y_bb),
        gp_model=gp_full,
        num_boost_round=140,
        verbose_eval=False,
    )
    bst_full.save_model(str(RUNTIME_DIR / "esca_gpboost_betabinomial.gpb"))

    # SHAP-weighted Meyer & Pebesma AOA reference from full training matrix + proxy fixed booster
    lgbm_proxy = LGBMRegressor(
        objective="cross_entropy",
        n_estimators=180,
        learning_rate=0.04,
        max_depth=5,
        num_leaves=24,
        min_child_samples=20,
        reg_lambda=3.0,
        colsample_bytree=0.85,
        monotone_constraints=mono,
        random_state=PRIMARY_SEED,
        verbose=-1,
    )
    lgbm_proxy.fit(x_full, y, sample_weight=trials_bb)
    sh_vals = shap.TreeExplainer(lgbm_proxy).shap_values(x_full[: min(800, len(x_full))])
    shap_w = np.mean(np.abs(np.asarray(sh_vals)), axis=0)
    aoa_ref = fit_aoa(x_full, shap_w, groups=df["site_key"].astype(str).to_numpy())

    # Global Conformal calibration object from held-out spatial CV residuals (using normalized DI/threshold & nested GroupKFold)!
    di_ratio_oof = (
        oof_banin["aoa_di_ratio"].to_numpy()
        if "aoa_di_ratio" in oof_banin.columns
        else oof_banin["aoa_di"].to_numpy() / max(aoa_ref.train_di_threshold, 1e-6)
    )
    calibrator = fit_esca_conformal_calibrator(
        y_cal=oof_banin["survival_prop"].to_numpy(),
        p_cal=oof_banin["pred_esca_gpboost_betabinomial"].to_numpy(),
        std_cal=np.clip(oof_banin["gpboost_bb_std"].to_numpy(), 0.02, 1.0),
        di_cal=di_ratio_oof,
        aoa_threshold=1.0,
        dur_cal=oof_banin["duration_months"].fillna(24.0).to_numpy(),
        cal_groups=oof_banin["spatial_block"].to_numpy() if "spatial_block" in oof_banin.columns else None,
        alpha=0.10,
    )

    with (RUNTIME_DIR / "survival_runtime_pack.pkl").open("wb") as f:
        pickle.dump({
            "num_cols": num_cols,
            "miss_cols": miss_cols,
            "avail_cats": avail_cats,
            "imputer": imp,
            "ohe": ohe,
            "feat_names": feat_names,
            "ref_lat": ref_lat,
            "ref_lon": ref_lon,
            "aoa": aoa_ref,
            "aoa_beta": calibrator.beta,
            "aoa_gamma": calibrator.gamma,
            "conformal_q90": calibrator.q_cal,
            "conformal_calibrator": calibrator,
        }, f)

    # Build lightweight species envelope & functional trait lookup JSON
    df_tg = pd.read_parquet(PROCESSED_DIR / "treegoer_matched_envelopes.parquet")
    sp_lookup: dict[str, Any] = {}
    banin_wd = df.groupby("species_canonical")["w_meanWD"].mean().to_dict()
    banin_nfix = df.groupby("species_canonical")["is_n_fixing_family"].max().to_dict()
    for _, row in df_tg.iterrows():
        sp = str(row["query_species"])
        if not bool(row.get("treegoer_matched")):
            continue
        rec = {k: (None if pd.isna(v) else (float(v) if isinstance(v, (int, float, np.number)) else v)) for k, v in row.items()}
        rec["w_meanWD"] = float(banin_wd[sp]) if sp in banin_wd and pd.notna(banin_wd[sp]) else None
        rec["is_n_fixing_family"] = int(banin_nfix.get(sp, 0))
        sp_lookup[sp] = rec

    write_json(RUNTIME_DIR / "esca_species_db.json", sp_lookup)

    manifest = {
        "stage0_model_sha256": compute_sha256(RUNTIME_DIR / "stage0_dst_model.pt"),
        "stage0_preprocessors_sha256": compute_sha256(RUNTIME_DIR / "stage0_preprocessors.pkl"),
        "gpboost_model_sha256": compute_sha256(RUNTIME_DIR / "esca_gpboost_betabinomial.gpb"),
        "survival_runtime_pack_sha256": compute_sha256(RUNTIME_DIR / "survival_runtime_pack.pkl"),
        "species_db_sha256": compute_sha256(RUNTIME_DIR / "esca_species_db.json"),
        "stage0_channels": list(noncircular_specs.keys()),
        "species_count": len(sp_lookup),
        "conformal_q90": round(calibrator.q_cal, 5),
        "aoa_gamma": calibrator.gamma,
        "aoa_beta": calibrator.beta,
        "aoa_threshold_di": round(aoa_ref.train_di_threshold, 5),
    }
    write_json(RUNTIME_DIR / "runtime_manifest.json", manifest)
    return manifest


if __name__ == "__main__":
    print(json.dumps(export_runtime_artifacts(), indent=2))
