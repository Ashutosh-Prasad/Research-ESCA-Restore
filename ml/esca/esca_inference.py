"""Fail-closed runtime inference engine for trained ESCA-Restore Stage 0-4 artifacts."""

from __future__ import annotations

import hashlib
import json
import pickle
from pathlib import Path
from typing import Any

import gpboost as gpb
import numpy as np
import pandas as pd
import torch

from ml.esca.config import ARTIFACTS_DIR, LOCAL_DATASETS, PROJECT_ROOT
from ml.esca.stage0_evidential_dst import CHANNEL_SPECS, EvidentialNeuralDST, combine_dempster_pair
from ml.esca.stage3_aoa_conformal import predict_esca_conformal_bounds, score_aoa
from ml.esca.stage4_portfolio_opt import _build_species_trait_distance_matrix, solve_site_portfolio_nsga2
from ml.esca.terrain_climate_math import (
    cmi_willmott,
    de_martonne_aridity,
    fao_aridity_index,
    standardized_niche_margin,
)

RUNTIME_DIR: Path = ARTIFACTS_DIR / "runtime"


class EscaRuntimeBundle:
    """Thread-safe container holding verified ESCA-Restore trained weights and preprocessors."""

    def __init__(self, runtime_dir: Path = RUNTIME_DIR) -> None:
        self.runtime_dir = runtime_dir
        manifest_path = runtime_dir / "runtime_manifest.json"
        if not manifest_path.exists():
            raise RuntimeError(
                "ESCA-Restore runtime artifacts not found. Run ESCA-Restore training before enabling inference."
            )
        self.manifest = json.loads(manifest_path.read_text(encoding="utf-8"))

        st0_path = runtime_dir / "stage0_dst_model.pt"
        gpb_path = runtime_dir / "esca_gpboost_betabinomial.gpb"
        expected_hashes = {
            "stage0_model_sha256": st0_path,
            "stage0_preprocessors_sha256": runtime_dir / "stage0_preprocessors.pkl",
            "gpboost_model_sha256": gpb_path,
            "survival_runtime_pack_sha256": runtime_dir / "survival_runtime_pack.pkl",
            "species_db_sha256": runtime_dir / "esca_species_db.json",
        }
        for manifest_key, file_path in expected_hashes.items():
            if manifest_key not in self.manifest or not file_path.exists() or _sha256_file(file_path) != self.manifest[manifest_key]:
                raise RuntimeError(f"SHA-256 verification failed or missing manifest key for {file_path.name}")

        ckpt = torch.load(st0_path, map_location="cpu", weights_only=False)
        self.dst_model = EvidentialNeuralDST(ckpt["channel_dims"], hidden_dim=24)
        self.dst_model.load_state_dict(ckpt["state_dict"])
        self.dst_model.eval()
        with (runtime_dir / "stage0_preprocessors.pkl").open("rb") as f:
            self.stage0_pack = pickle.load(f)
        self.stage0_channels = tuple(ckpt.get("channel_specs", self.stage0_pack.dims).keys())

        self.booster = gpb.Booster(model_file=str(gpb_path))
        with (runtime_dir / "survival_runtime_pack.pkl").open("rb") as f:
            self.surv_pack = pickle.load(f)
        self.species_db: dict[str, Any] = json.loads(
            (runtime_dir / "esca_species_db.json").read_text(encoding="utf-8")
        )
        self.common_to_scientific: dict[str, str] = _load_common_species_aliases(self.species_db)

    def screen_stage0(self, payload: dict[str, Any]) -> dict[str, Any]:
        """Run trained non-circular Evidential Neural DST prior + physical EO Dempster fusion."""
        row = {col: payload.get(col, np.nan) for cols in CHANNEL_SPECS.values() for col in cols}
        # Map camelCase GeoDataService / Flask inputs cleanly into canonical Stage 0 channel schema
        if payload.get("imperviousScore") is not None:
            row["imperviousScore"] = _f(payload.get("imperviousScore"))
        for k_map in ("waterNearby", "majorRoadNearby", "buildingNearby", "industrialNearby", "residentialNearby"):
            if k_map in payload and payload[k_map] is not None:
                row[k_map] = 1.0 if bool(payload[k_map]) else 0.0
        elev = _first_num(payload, "pc_dem_elev_m", "dem_elev_m", "elevation")
        slope = _first_num(payload, "pc_dem_slope_deg", "dem_slope_deg", "slope")
        if elev is not None:
            row["pc_dem_elev_m"] = elev
        if slope is not None:
            row["pc_dem_slope_deg"] = slope
        jrc_occ = _first_num(payload, "pc_jrc_occurrence", "jrcWaterOccurrence")
        jrc_seas = _first_num(payload, "pc_jrc_seasonality", "jrcWaterSeasonality")
        if jrc_occ is not None:
            row["pc_jrc_occurrence"] = jrc_occ
        if jrc_seas is not None:
            row["pc_jrc_seasonality"] = jrc_seas
        wc_code = _first_num(payload, "esaWorldCoverCode", "wc_code")
        if wc_code is not None:
            wc_int = int(round(wc_code))
            row["wc_is_builtup"] = 1.0 if wc_int == 50 else 0.0
            row["wc_is_water"] = 1.0 if wc_int == 80 else 0.0
            row["wc_is_vegetated"] = 1.0 if wc_int in (10, 20, 30, 40, 90, 95) else 0.0
            row["wc_is_barren"] = 1.0 if wc_int in (60, 70, 100) else 0.0
            row["pc_wc_quality"] = 1.0
        soil_map = {
            "soil_phh2o_mean": ("soil_phh2o_mean", "soilPh"),
            "soil_clay_mean": ("soil_clay_mean", "soilClay"),
            "soil_sand_mean": ("soil_sand_mean", "soilSand"),
            "soil_soc_mean": ("soil_soc_mean", "soilSoc"),
            "soil_cec_mean": ("soil_cec_mean", "soilCec"),
            "soil_bdod_mean": ("soil_bdod_mean", "soilBdod"),
        }
        for dst_k, aliases in soil_map.items():
            v = _first_num(payload, *aliases)
            if v is not None:
                row[dst_k] = v
        p_ann = _first_num(payload, "clim_precip_annual_mm", "rainfall")
        t_mean = _first_num(payload, "clim_temp_mean_c", "temperature")
        et0 = _first_num(payload, "power_et0_annual_mm", "clim_pet_annual_mm")
        if payload.get("clim_ai_fao") is not None:
            row["clim_ai_fao"] = _f(payload.get("clim_ai_fao"))
        elif p_ann is not None and et0 is not None:
            row["clim_ai_fao"] = fao_aridity_index(p_ann, et0)

        df_one = pd.DataFrame([row])
        x_dict: dict[str, torch.Tensor] = {}
        for ch in self.stage0_channels:
            cols = CHANNEL_SPECS[ch]
            avail = [c for c in cols if c in df_one.columns]
            raw = df_one[avail].astype(float).to_numpy()
            miss = np.isnan(raw).astype(np.float32)
            imp = self.stage0_pack.imputers[ch].transform(raw)
            sc = self.stage0_pack.scalers[ch].transform(imp)
            x_dict[ch] = torch.from_numpy(np.hstack([sc, miss]).astype(np.float32))

        with torch.no_grad():
            out = self.dst_model(x_dict)

        fused_bpa = out["fused_bpa"]
        cum_non_conflict = 1.0 - out["conflict_mass"]
        if "eo_stac" not in self.stage0_channels:
            bpa_eo = _physical_eo_observation_bpa(wc_code, jrc_occ)
            if bpa_eo is not None:
                fused_bpa, step_k = combine_dempster_pair(fused_bpa, bpa_eo, conflict_to_ignorance=False)
                cum_non_conflict = cum_non_conflict * torch.clamp(1.0 - step_k, min=1e-6)

        bel_p = float(fused_bpa[0, 1])
        pl_p = float(1.0 - fused_bpa[0, 0])
        vacuity = float(fused_bpa[0, 2])
        bet_p = float(bel_p + 0.5 * vacuity)
        conflict_k = float(1.0 - cum_non_conflict[0])
        decision = "PLANTABLE"
        if bel_p < 0.35 and (1.0 - pl_p) > 0.65:
            decision = "BLOCKED"
        elif conflict_k > 0.25 or vacuity > 0.40:
            decision = "AUDIT_CONFLICT"

        return {
            "plantableProbability": round(bet_p, 4),
            "beliefPlantable": round(bel_p, 4),
            "plausibilityPlantable": round(pl_p, 4),
            "conflictMassK": round(conflict_k, 4),
            "epistemicVacuityTheta": round(vacuity, 4),
            "surfaceDecision": decision,
        }

    def predict_species_survival(
        self,
        site_env: dict[str, Any],
        species_name: str,
        duration_months: float = 24.0,
    ) -> dict[str, Any]:
        """Predict species survival probability, AOA Dissimilarity Index, and Conformal 90% Interval."""
        sp_key = self._resolve_species_key(species_name)
        sp_meta = self.species_db.get(sp_key, {})

        t_mean = _first_num(site_env, "clim_temp_mean_c", "temperature")
        p_ann = _first_num(site_env, "clim_precip_annual_mm", "rainfall")
        pet_ann = _f(site_env.get("clim_pet_annual_mm"))
        et0 = _first_num(site_env, "power_et0_annual_mm", "clim_pet_annual_mm")
        t_max = _f(site_env.get("clim_temp_warmest_max_c"))
        t_min = _f(site_env.get("clim_temp_coldest_min_c"))
        therm_amp = (t_max - t_min) if (t_max is not None and t_min is not None) else _f(site_env.get("clim_thermal_amplitude_c"))
        ai_fao = fao_aridity_index(p_ann, et0) if (p_ann is not None and et0 is not None) else _f(site_env.get("clim_ai_fao"))
        ai_dm = de_martonne_aridity(p_ann, t_mean) if (p_ann is not None and t_mean is not None) else None
        cmi = cmi_willmott(p_ann, et0) if (p_ann is not None and et0 is not None) else _f(site_env.get("clim_cmi"))

        row: dict[str, Any] = {
            "log_duration_months": float(np.log1p(max(duration_months, 1.0))),
            "duration_months": float(max(duration_months, 1.0)),
            "clim_temp_mean_c": t_mean,
            "clim_temp_warmest_max_c": t_max,
            "clim_temp_coldest_min_c": t_min,
            "clim_thermal_amplitude_c": therm_amp,
            "clim_temp_seasonality_sd": _f(site_env.get("clim_temp_seasonality_sd")),
            "clim_precip_annual_mm": p_ann,
            "clim_precip_seasonality_cv": _f(site_env.get("clim_precip_seasonality_cv")),
            "clim_precip_driest_quarter_mm": _f(site_env.get("clim_precip_driest_quarter_mm")),
            "clim_precip_warmest_quarter_mm": _f(site_env.get("clim_precip_warmest_quarter_mm")),
            "clim_pet_annual_mm": pet_ann,
            "clim_ai_fao": ai_fao,
            "clim_ai_dm": ai_dm,
            "clim_cmi": cmi,
            "power_et0_annual_mm": et0,
            "power_dry_months_lt100": _f(site_env.get("power_dry_months_lt100")),
            "power_dry_months_bg": _f(site_env.get("power_dry_months_bg")),
            "power_rh2m_pct": _f(site_env.get("power_rh2m_pct")),
            "power_solar_mj_m2_day": _f(site_env.get("power_solar_mj_m2_day")),
            "power_wind_ws2m_ms": _f(site_env.get("power_wind_ws2m_ms")),
            "dem_elev_m": _first_num(site_env, "dem_elev_m", "elevation"),
            "dem_slope_deg": _first_num(site_env, "dem_slope_deg", "slope"),
            "dem_tri_m": _f(site_env.get("dem_tri_m")),
            "dem_tpi_m": _f(site_env.get("dem_tpi_m")),
            "soil_phh2o_mean": _first_num(site_env, "soil_phh2o_mean", "soilPh"),
            "soil_clay_mean": _first_num(site_env, "soil_clay_mean", "soilClay"),
            "soil_sand_mean": _first_num(site_env, "soil_sand_mean", "soilSand"),
            "soil_silt_mean": _first_num(site_env, "soil_silt_mean", "soilSilt"),
            "soil_soc_mean": _first_num(site_env, "soil_soc_mean", "soilSoc"),
            "soil_cec_mean": _first_num(site_env, "soil_cec_mean", "soilCec"),
            "soil_bdod_mean": _first_num(site_env, "soil_bdod_mean", "soilBdod"),
            "soil_nitrogen_mean": _first_num(site_env, "soil_nitrogen_mean", "soilNitrogen"),
            "w_meanWD": sp_meta.get("w_meanWD"),
            "is_n_fixing_family": sp_meta.get("is_n_fixing_family", 0),
            "treegoer_matched": 1.0 if sp_meta else 0.0,
            "disturbance": str(site_env.get("disturbance", "AG")),
            "forest_condition": str(site_env.get("forest_condition", "open_degraded")),
        }

        tail_vals = []
        for bvar, scol in (("bio01", "clim_temp_mean_c"), ("bio05", "clim_temp_warmest_max_c"),
                           ("bio06", "clim_temp_coldest_min_c"), ("bio07", "clim_thermal_amplitude_c"),
                           ("bio12", "clim_precip_annual_mm"), ("bio15", "clim_precip_seasonality_cv"),
                           ("bio17", "clim_precip_driest_quarter_mm"), ("bio18", "clim_precip_warmest_quarter_mm")):
            z, tl, _ = standardized_niche_margin(
                row.get(scol),
                sp_meta.get(f"{bvar}_q25"),
                sp_meta.get(f"{bvar}_q50"),
                sp_meta.get(f"{bvar}_q75"),
                sp_meta.get(f"{bvar}_q05"),
                sp_meta.get(f"{bvar}_q95"),
            )
            row[f"niche_z_{bvar}"] = z
            row[f"niche_tail_{bvar}"] = tl
            if tl is not None:
                tail_vals.append(tl)

        # CMI margin
        c_q05, c_q95 = sp_meta.get("cmi_q05"), sp_meta.get("cmi_q95")
        if cmi is not None and c_q05 is not None and c_q95 is not None:
            span = max(float(c_q95) - float(c_q05), 0.05)
            row["niche_tail_cmi"] = max(0.0, (float(c_q05) - cmi) / span, (cmi - float(c_q95)) / span)
            tail_vals.append(row["niche_tail_cmi"])
        row["niche_max_tail_exceed"] = max(tail_vals) if tail_vals else None

        pack = self.surv_pack
        num_cols = pack["num_cols"]
        raw_num = np.array([[np.nan if row.get(c) is None else float(row.get(c)) for c in num_cols]], dtype=float)
        x_num = pack["imputer"].transform(raw_num)
        if pack["miss_cols"]:
            miss = np.isnan(raw_num[:, pack["miss_cols"]]).astype(float)
            x_num = np.hstack([x_num, miss])

        cat_df = pd.DataFrame([{c: str(row.get(c, "UNKNOWN")) for c in pack["avail_cats"]}])
        x_cat = pack["ohe"].transform(cat_df)
        x_full = np.hstack([x_num, x_cat]).astype(np.float64)

        re_pred = np.array([["__unseen_study__", sp_key or "__unseen_species__"]])
        pred = self.booster.predict(
            data=x_full,
            group_data_pred=re_pred,
            predict_var=False,
            pred_latent=False,
        )
        pred_lat = self.booster.predict(
            data=x_full,
            group_data_pred=re_pred,
            predict_var=True,
            pred_latent=True,
        )
        p_hat = float(np.clip(pred["response_mean"][0], 1e-4, 1.0 - 1e-4))
        var_lat = max(float(pred_lat["random_effect_cov"][0]), 1e-6)
        std_hat = float(np.clip(p_hat * (1.0 - p_hat) * np.sqrt(var_lat), 0.02, 1.0))

        di_arr, in_aoa_arr = score_aoa(pack["aoa"], x_full)
        di = float(di_arr[0])
        inside_aoa = bool(in_aoa_arr[0])
        aoa_thr = max(float(pack["aoa"].train_di_threshold), 1e-6)
        di_ratio = di / aoa_thr

        if "conformal_calibrator" in pack:
            lo_arr, hi_arr = predict_esca_conformal_bounds(
                pack["conformal_calibrator"],
                p_query=np.array([p_hat]),
                std_query=np.array([std_hat]),
                di_query=np.array([di_ratio]),
                dur_query=np.array([duration_months]),
            )
            conf_lo = float(lo_arr[0])
            conf_hi = float(hi_arr[0])
        else:
            mult = std_hat * (1.0 + pack["aoa_beta"] * max(0.0, di_ratio - 1.0))
            half_w = pack["conformal_q90"] * mult
            conf_lo = float(np.clip(p_hat - half_w, 0.0, 1.0))
            conf_hi = float(np.clip(p_hat + half_w, 0.0, 1.0))

        decision = "DEFER_FIELD_AUDIT"
        decision_reason: str | None = None
        if not sp_meta:
            decision = "DEFER_FIELD_AUDIT"
            decision_reason = "species_missing_runtime_treegoer_envelope"
        elif inside_aoa and conf_lo >= 0.50:
            decision = "RECOMMEND"
        elif conf_hi < 0.50:
            decision = "UNSUITABLE"

        result = {
            "speciesResolved": sp_key,
            "treegoerMatched": bool(sp_meta),
            "predictedSurvivalProb": round(p_hat, 4),
            "survivalScore100": round(p_hat * 100.0, 2),
            "conformal90Lower": round(conf_lo, 4),
            "conformal90Upper": round(conf_hi, 4),
            "aoaDissimilarityIndex": round(di, 4),
            "insideAoa": inside_aoa,
            "threeWayDecision": decision,
            "nicheMaxTailExceed": round(float(row["niche_max_tail_exceed"]), 4)
            if row.get("niche_max_tail_exceed") is not None
            else None,
        }
        if decision_reason is not None:
            result["decisionReason"] = decision_reason
        return result

    def optimize_portfolio(
        self,
        site_env: dict[str, Any],
        candidate_species: list[str] | None = None,
        w_max: float = 0.45,
        duration_months: float = 24.0,
    ) -> dict[str, Any]:
        """Compute Pareto Conformal-LCB NSGA-II multi-species restoration mixture."""
        if not isinstance(site_env, dict):
            raise ValueError("Site environment must be a JSON object.")
        if candidate_species is not None and (
            not isinstance(candidate_species, list)
            or not candidate_species
            or any(not isinstance(species, str) or not species.strip() for species in candidate_species)
        ):
            raise ValueError("candidate_species must be a non-empty list of species names.")
        if (
            isinstance(w_max, bool)
            or not isinstance(w_max, (int, float, np.number))
            or not np.isfinite(w_max)
            or not 0.0 < w_max <= 1.0
        ):
            raise ValueError("w_max must be finite and in the interval (0, 1].")
        if (
            isinstance(duration_months, bool)
            or not isinstance(duration_months, (int, float, np.number))
            or not np.isfinite(duration_months)
            or duration_months <= 0.0
        ):
            raise ValueError("duration_months must be finite and greater than zero.")
        pool = candidate_species or sorted(self.species_db.keys())[:25]
        rows = []
        excluded_missing_stress: list[str] = []
        for sp in pool:
            pr = self.predict_species_survival(site_env, sp, duration_months=duration_months)
            if not pr["treegoerMatched"]:
                excluded_missing_stress.append(pr["speciesResolved"])
                continue
            meta = self.species_db.get(pr["speciesResolved"], {})
            stress_sig = _extract_portfolio_stress(site_env, meta)
            if any(
                stress_sig.get(k) is None
                for k in ("extreme_p90_heat_exceed", "extreme_p10_dry_exceed", "extreme_p10_cmi_exceed")
            ):
                excluded_missing_stress.append(pr["speciesResolved"])
                continue
            rows.append({
                "species_canonical": pr["speciesResolved"],
                "pred_esca_gpboost_betabinomial": pr["predictedSurvivalProb"],
                "conformal90_lower": pr["conformal90Lower"],
                "conformal90_upper": pr["conformal90Upper"],
                "survival_prop": pr["predictedSurvivalProb"],
                "w_meanWD": meta.get("w_meanWD"),
                "is_n_fixing_family": meta.get("is_n_fixing_family", 0),
                "bio01_breadth_pct": meta.get("bio01_breadth_pct"),
                "bio12_breadth_pct": meta.get("bio12_breadth_pct"),
                **stress_sig,
                "insideAoa": pr["insideAoa"],
                "decision": pr["threeWayDecision"],
            })
        if len(rows) < 2:
            raise ValueError(
                "Insufficient candidate species with complete TreeGOER climate-extreme stress quantiles "
                f"(found {len(rows)}; excluded {len(excluded_missing_stress)})."
            )
        df_cand = pd.DataFrame(rows).sort_values("conformal90_lower", ascending=False).head(10).reset_index(drop=True)
        opt = solve_site_portfolio_nsga2(df_cand, w_max=w_max, seed=42, use_conformal_lower_bound=True)
        weights = opt["weights"].copy()
        keep_mask = weights >= 0.01
        if not np.any(keep_mask):
            keep_mask = np.ones(len(weights), dtype=bool)
        kept_w = np.where(keep_mask, weights, 0.0)
        cap = max(float(w_max), 1.0 / max(1, int(keep_mask.sum())) + 1e-4)
        for _ in range(10):
            s = float(kept_w.sum())
            if s > 0:
                kept_w = kept_w / s
            if kept_w.max() <= cap + 1e-6:
                break
            over = kept_w > cap
            excess = float((kept_w[over] - cap).sum())
            kept_w[over] = cap
            under = keep_mask & (~over) & (kept_w < cap)
            if not np.any(under):
                break
            u_sum = float(kept_w[under].sum())
            if u_sum > 0:
                kept_w[under] += excess * (kept_w[under] / u_sum)
            else:
                kept_w[under] += excess / int(under.sum())

        lcb_vec = df_cand["conformal90_lower"].to_numpy(dtype=float)
        pred_vec = df_cand["pred_esca_gpboost_betabinomial"].to_numpy(dtype=float)
        stress_vec = (
            df_cand["extreme_p90_heat_exceed"].to_numpy(dtype=float)
            + df_cand["extreme_p10_dry_exceed"].to_numpy(dtype=float)
            + df_cand["extreme_p10_cmi_exceed"].to_numpy(dtype=float)
        )
        dmat = _build_species_trait_distance_matrix(df_cand)
        allocation = [
            {
                "species": str(df_cand.loc[i, "species_canonical"]),
                "weight": round(float(kept_w[i]), 4),
                "predictedSurvivalProb": round(float(df_cand.loc[i, "pred_esca_gpboost_betabinomial"]), 4),
                "conformal90Lower": round(float(df_cand.loc[i, "conformal90_lower"]), 4),
                "threeWayDecision": str(df_cand.loc[i, "decision"]),
            }
            for i in range(len(df_cand))
            if keep_mask[i]
        ]
        allocation.sort(key=lambda r: r["weight"], reverse=True)
        return {
            "expectedLowerBoundSurvival": round(float(kept_w @ lcb_vec), 4),
            "expectedMeanSurvival": round(float(kept_w @ pred_vec), 4),
            "raoTraitDiversity": round(float(kept_w @ dmat @ kept_w), 4),
            "climateExtremeRisk": round(float(kept_w @ stress_vec), 4),
            "excludedMissingStressSpecies": excluded_missing_stress,
            "allocation": allocation,
        }

    def _resolve_species_key(self, raw_name: str) -> str:
        clean = raw_name.strip()
        if clean in self.species_db:
            return clean
        low = clean.lower()
        for k in self.species_db:
            if k.lower() == low:
                return k
        mapped = self.common_to_scientific.get(low)
        if mapped:
            return mapped
        return clean


def _physical_eo_observation_bpa(
    wc_code: float | None, jrc_occ: float | None
) -> torch.Tensor | None:
    """Convert live ESA WorldCover / JRC surface water observations to a [m(B), m(P), m(Theta)] BPA."""
    if wc_code is None and jrc_occ is None:
        return None
    wc_int = int(round(wc_code)) if wc_code is not None else None
    if wc_int == 80 or (jrc_occ is not None and jrc_occ >= 50.0):
        vec = [0.92, 0.0, 0.08]
    elif wc_int == 50:
        vec = [0.88, 0.0, 0.12]
    elif wc_int in (60, 70, 100):
        vec = [0.75, 0.05, 0.20]
    elif jrc_occ is not None and jrc_occ >= 20.0:
        vec = [0.55, 0.10, 0.35]
    elif wc_int in (10, 20, 30, 40, 90, 95):
        vec = [0.02, 0.85, 0.13]
    else:
        return None
    return torch.tensor([vec], dtype=torch.float32)


def _extract_portfolio_stress(site_env: dict[str, Any], sp_meta: dict[str, Any]) -> dict[str, float | None]:
    """Compute species-specific standardized heat, drought, and CMI exceedance signals (None if quantiles missing)."""
    t_max = _f(site_env.get("clim_temp_warmest_max_c"))
    t90 = _first_num(site_env, "power_p90_tmax_warmest_c", "clim_temp_warmest_max_c")
    p_ann = _first_num(site_env, "clim_precip_annual_mm", "rainfall")
    p10 = _f(site_env.get("power_p10_precip_mm"))
    cmi10 = _f(site_env.get("power_p10_cmi"))

    z05, _, _ = standardized_niche_margin(
        t_max, sp_meta.get("bio05_q25"), sp_meta.get("bio05_q50"), sp_meta.get("bio05_q75"),
        sp_meta.get("bio05_q05"), sp_meta.get("bio05_q95"),
    )
    z12, _, _ = standardized_niche_margin(
        p_ann, sp_meta.get("bio12_q25"), sp_meta.get("bio12_q50"), sp_meta.get("bio12_q75"),
        sp_meta.get("bio12_q05"), sp_meta.get("bio12_q95"),
    )

    q25_t, q75_t, q95_t = sp_meta.get("bio05_q25"), sp_meta.get("bio05_q75"), sp_meta.get("bio05_q95")
    heat_ex: float | None = None
    if t90 is not None and q95_t is not None and q25_t is not None and q75_t is not None:
        iqr_t = max(float(q75_t) - float(q25_t), 0.5)
        heat_ex = max(0.0, (float(t90) - float(q95_t)) / iqr_t)

    q25_p, q75_p, q05_p = sp_meta.get("bio12_q25"), sp_meta.get("bio12_q75"), sp_meta.get("bio12_q05")
    dry_ex: float | None = None
    if p10 is not None and q05_p is not None and q25_p is not None and q75_p is not None:
        iqr_p = max(float(q75_p) - float(q25_p), 50.0)
        dry_ex = max(0.0, (float(q05_p) - float(p10)) / iqr_p)

    c_q05, c_q95 = sp_meta.get("cmi_q05"), sp_meta.get("cmi_q95")
    cmi_ex: float | None = None
    if cmi10 is not None and c_q05 is not None and c_q95 is not None:
        cmi_span = max(float(c_q95) - float(c_q05), 0.05)
        cmi_ex = max(0.0, (float(c_q05) - float(cmi10)) / cmi_span)
    return {
        "niche_z_bio05": None if z05 is None else float(z05),
        "niche_z_bio12": None if z12 is None else float(z12),
        "extreme_p90_heat_exceed": heat_ex,
        "extreme_p10_dry_exceed": dry_ex,
        "extreme_p10_cmi_exceed": cmi_ex,
    }


def _sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def _load_common_species_aliases(species_db: dict[str, Any]) -> dict[str, str]:
    db_lower = {k.lower(): k for k in species_db}
    aliases: dict[str, str] = {}
    # Known orthographic synonym between runtime plants.json and TreeGOER spelling
    if "swietenia mahogani" in db_lower:
        aliases["swietenia mahagoni"] = db_lower["swietenia mahogani"]
    plants_path = PROJECT_ROOT / "src" / "main" / "resources" / "plants.json"
    if plants_path.exists():
        for row in json.loads(plants_path.read_text(encoding="utf-8")):
            name = str(row.get("name", "")).strip().lower()
            sci = str(row.get("scientificName", "")).strip().lower()
            if name and sci in db_lower:
                aliases[name] = db_lower[sci]
    cat_path = LOCAL_DATASETS.get("indian_catalog")
    if cat_path and cat_path.exists():
        for row in json.loads(cat_path.read_text(encoding="utf-8")):
            cname = str(row.get("common_name", "")).strip().lower()
            sci = str(row.get("scientific_name", "")).strip().lower()
            if cname and sci in db_lower:
                aliases.setdefault(cname, db_lower[sci])
    return aliases


def _first_num(d: dict[str, Any], *keys: str) -> float | None:
    for k in keys:
        if k in d and d[k] is not None:
            v = _f(d[k])
            if v is not None:
                return v
    return None


def _f(val: Any) -> float | None:
    if val is None:
        return None
    try:
        v = float(val)
        return None if np.isnan(v) else v
    except (TypeError, ValueError):
        return None
