"""Stage 4: Conformal-LCB Multi-Objective Restoration Portfolio Optimization (NSGA-II)."""

from __future__ import annotations

import json
from typing import Any

import numpy as np
import pandas as pd
from pymoo.algorithms.moo.nsga2 import NSGA2
from pymoo.core.problem import Problem
from pymoo.indicators.hv import HV
from pymoo.optimize import minimize
from scipy.stats import wilcoxon

from ml.esca.config import ARTIFACTS_DIR, PRIMARY_SEED, ensure_directories, write_json

TRAIT_DIVERSITY_COLS = [
    "w_meanWD",
    "is_n_fixing_family",
    "bio01_breadth_pct",
    "bio12_breadth_pct",
    "niche_z_bio05",
    "niche_z_bio12",
]


def _build_species_trait_distance_matrix(site_df: pd.DataFrame) -> np.ndarray:
    """Compute pairwise normalized Euclidean functional-trait distance across candidate species."""
    k = len(site_df)
    if k <= 1:
        return np.zeros((k, k))
    mat = site_df[TRAIT_DIVERSITY_COLS].astype(float).copy()
    for col in mat.columns:
        col_med = mat[col].median()
        mat[col] = mat[col].fillna(0.0 if pd.isna(col_med) else col_med)
        sd = mat[col].std()
        mat[col] = (mat[col] - mat[col].mean()) / (sd if sd > 1e-6 else 1.0)
    arr = mat.to_numpy()
    diffs = arr[:, None, :] - arr[None, :, :]
    d = np.sqrt(np.mean(diffs ** 2, axis=-1))
    max_d = float(np.max(d))
    return d / max(max_d, 1e-6)


class RestorationPortfolioProblem(Problem):
    """Conformal Lower-Bound Survival vs Rao Functional Diversity vs Observed Climate-Extreme Stress Risk."""

    def __init__(
        self,
        lower_survival: np.ndarray,
        trait_dist_matrix: np.ndarray,
        extreme_stress: np.ndarray,
        w_max: float = 0.45,
    ) -> None:
        self.lower_survival = lower_survival
        self.trait_dist_matrix = trait_dist_matrix
        self.extreme_stress = extreme_stress
        self.w_max = w_max
        k = len(lower_survival)
        super().__init__(n_var=k, n_obj=3, n_ieq_constr=0, xl=0.0, xu=1.0)

    def _project_weights(self, x: np.ndarray) -> np.ndarray:
        """Exact iterative capped-simplex projection: sum_i w_i = 1 and 0 <= w_i <= w_max."""
        w = np.maximum(x, 1e-8)
        w = w / np.maximum(w.sum(axis=1, keepdims=True), 1e-12)
        k = w.shape[1]
        for row_idx in range(w.shape[0]):
            v = w[row_idx].copy()
            free = np.ones(k, dtype=bool)
            budget = 1.0
            for _ in range(k + 1):
                if not np.any(free):
                    break
                s_free = float(np.sum(v[free]))
                if s_free <= 0.0:
                    v[free] = budget / float(np.sum(free))
                else:
                    v[free] = v[free] * (budget / s_free)
                over = free & (v > self.w_max)
                if not np.any(over):
                    break
                v[over] = self.w_max
                free[over] = False
                budget = max(0.0, 1.0 - float(np.sum(~free)) * self.w_max)
            w[row_idx] = v / max(float(np.sum(v)), 1e-12)
        return w

    def _evaluate(self, x: np.ndarray, out: dict[str, Any], *args: Any, **kwargs: Any) -> None:
        w = self._project_weights(x)
        # Minimize -Expected Conformal Lower-Bound Survival
        f1 = -(w @ self.lower_survival)
        # Minimize -Rao's Quadratic Trait Diversity: sum_{s,r} w_s w_r d(s,r)
        rao = np.einsum("ni,ij,nj->n", w, self.trait_dist_matrix, w)
        f2 = -rao
        # Minimize Weighted Observed Historical Extreme Climate Tail Risk
        f3 = w @ self.extreme_stress
        out["F"] = np.column_stack([f1, f2, f3])


def solve_site_portfolio_nsga2(
    site_df: pd.DataFrame,
    w_max: float = 0.45,
    seed: int = PRIMARY_SEED,
    use_conformal_lower_bound: bool = True,
) -> dict[str, Any]:
    """Optimize multi-species weights on one held-out site via pymoo NSGA-II."""
    k = len(site_df)
    true_lcb = site_df["conformal90_lower"].to_numpy(dtype=float)
    point_pred = site_df["pred_esca_gpboost_betabinomial"].to_numpy(dtype=float)
    opt_survival_obj = true_lcb if use_conformal_lower_bound else point_pred
    realized = site_df["survival_prop"].to_numpy(dtype=float)
    stress = (
        site_df["extreme_p90_heat_exceed"].fillna(0.0).to_numpy(dtype=float)
        + site_df["extreme_p10_dry_exceed"].fillna(0.0).to_numpy(dtype=float)
        + site_df["extreme_p10_cmi_exceed"].fillna(0.0).to_numpy(dtype=float)
    )
    dmat = _build_species_trait_distance_matrix(site_df)

    prob = RestorationPortfolioProblem(opt_survival_obj, dmat, stress, w_max=min(max(w_max, 1.0 / k + 1e-4), 1.0))
    res = minimize(
        prob,
        NSGA2(pop_size=48, eliminate_duplicates=True),
        ("n_gen", 60),
        seed=seed,
        verbose=False,
    )
    pareto_w = prob._project_weights(np.atleast_2d(res.X))
    pareto_f = np.atleast_2d(res.F)

    # Select knee/balanced Pareto compromise using normalized Utopia distance (zero arbitrary objective weights!)
    f_min = pareto_f.min(axis=0)
    f_max = pareto_f.max(axis=0)
    f_norm = (pareto_f - f_min) / np.maximum(f_max - f_min, 1e-6)
    knee_idx = int(np.argmin(np.linalg.norm(f_norm, axis=1)))
    w_opt = pareto_w[knee_idx]

    # Hypervolume in normalized [0,1]^3 objective space relative to nadir [1.1, 1.1, 1.1]
    hv = float(HV(ref_point=np.array([1.1, 1.1, 1.1]))(f_norm))

    return {
        "weights": w_opt,
        "pareto_hv_norm": hv,
        "predicted_lcb_survival": float(w_opt @ true_lcb),
        "predicted_mean_survival": float(w_opt @ point_pred),
        "claimed_objective_survival": float(w_opt @ opt_survival_obj),
        "realized_survival": float(w_opt @ realized),
        "rao_diversity": float(w_opt @ dmat @ w_opt),
        "climate_extreme_risk": float(w_opt @ stress),
    }


def run_stage4_portfolio_benchmark() -> dict[str, Any]:
    """Benchmark Top-1 Monoculture vs Equal-Weight vs Point-NSGA2 vs ESCA Conformal-LCB NSGA2 on multi-species sites."""
    ensure_directories()
    oof = pd.read_parquet(ARTIFACTS_DIR / "banin_oof_predictions.parquet")

    # Aggregate unique (site_key, species_canonical) holding out species-site means on unseen spatial blocks
    site_sp = (
        oof.groupby(["site_key", "country", "species_canonical"], as_index=False)
        .agg({
            "survival_prop": "mean",
            "pred_esca_gpboost_betabinomial": "mean",
            "conformal90_lower": "mean",
            "conformal90_upper": "mean",
            "w_meanWD": "mean",
            "is_n_fixing_family": "max",
            "bio01_breadth_pct": "mean",
            "bio12_breadth_pct": "mean",
            "niche_z_bio05": "mean",
            "niche_z_bio12": "mean",
            "extreme_p90_heat_exceed": "mean",
            "extreme_p10_dry_exceed": "mean",
            "extreme_p10_cmi_exceed": "mean",
        })
    )

    counts = site_sp.groupby("site_key").size()
    multi_sites = counts[counts >= 5].index.tolist()

    strategies: dict[str, list[dict[str, float]]] = {
        "top1_monoculture": [],
        "equal_weight_mixture": [],
        "point_nsga2_no_conformal": [],
        "esca_conformal_nsga2_wmax45": [],
    }
    site_details = []

    for sk in multi_sites:
        sdf = site_sp[site_sp["site_key"] == sk].reset_index(drop=True)
        k = len(sdf)
        realized = sdf["survival_prop"].to_numpy(dtype=float)
        point_p = sdf["pred_esca_gpboost_betabinomial"].to_numpy(dtype=float)
        lcb = sdf["conformal90_lower"].to_numpy(dtype=float)
        stress = (
            sdf["extreme_p90_heat_exceed"].fillna(0.0).to_numpy(dtype=float)
            + sdf["extreme_p10_dry_exceed"].fillna(0.0).to_numpy(dtype=float)
            + sdf["extreme_p10_cmi_exceed"].fillna(0.0).to_numpy(dtype=float)
        )
        dmat = _build_species_trait_distance_matrix(sdf)

        # 1. Top-1 Monoculture (pure highest point prediction)
        w_top1 = np.zeros(k)
        w_top1[int(np.argmax(point_p))] = 1.0
        strategies["top1_monoculture"].append({
            "realized": float(w_top1 @ realized),
            "lcb": float(w_top1 @ lcb),
            "point": float(w_top1 @ point_p),
            "claimed": float(w_top1 @ point_p),
            "rao": float(w_top1 @ dmat @ w_top1),
            "stress": float(w_top1 @ stress),
            "shortfall_vs_lcb": max(0.0, float(w_top1 @ lcb) - float(w_top1 @ realized)),
            "shortfall_vs_point": max(0.0, float(w_top1 @ point_p) - float(w_top1 @ realized)),
            "shortfall_vs_claimed": max(0.0, float(w_top1 @ point_p) - float(w_top1 @ realized)),
        })

        # 2. Naive Uniform Equal Weight
        w_eq = np.full(k, 1.0 / k)
        strategies["equal_weight_mixture"].append({
            "realized": float(w_eq @ realized),
            "lcb": float(w_eq @ lcb),
            "point": float(w_eq @ point_p),
            "claimed": float(w_eq @ point_p),
            "rao": float(w_eq @ dmat @ w_eq),
            "stress": float(w_eq @ stress),
            "shortfall_vs_lcb": max(0.0, float(w_eq @ lcb) - float(w_eq @ realized)),
            "shortfall_vs_point": max(0.0, float(w_eq @ point_p) - float(w_eq @ realized)),
            "shortfall_vs_claimed": max(0.0, float(w_eq @ point_p) - float(w_eq @ realized)),
        })

        # 3. Point-Estimate NSGA-II
        pt_opt = solve_site_portfolio_nsga2(sdf, w_max=0.45, seed=PRIMARY_SEED, use_conformal_lower_bound=False)
        strategies["point_nsga2_no_conformal"].append({
            "realized": pt_opt["realized_survival"],
            "lcb": pt_opt["predicted_lcb_survival"],
            "point": pt_opt["predicted_mean_survival"],
            "claimed": pt_opt["claimed_objective_survival"],
            "rao": pt_opt["rao_diversity"],
            "stress": pt_opt["climate_extreme_risk"],
            "hv": pt_opt["pareto_hv_norm"],
            "shortfall_vs_lcb": max(0.0, pt_opt["predicted_lcb_survival"] - pt_opt["realized_survival"]),
            "shortfall_vs_point": max(0.0, pt_opt["predicted_mean_survival"] - pt_opt["realized_survival"]),
            "shortfall_vs_claimed": max(0.0, pt_opt["claimed_objective_survival"] - pt_opt["realized_survival"]),
        })

        # 4. Proposed ESCA Conformal-LCB NSGA-II (w_max=0.45)
        esca_opt = solve_site_portfolio_nsga2(sdf, w_max=0.45, seed=PRIMARY_SEED, use_conformal_lower_bound=True)
        strategies["esca_conformal_nsga2_wmax45"].append({
            "realized": esca_opt["realized_survival"],
            "lcb": esca_opt["predicted_lcb_survival"],
            "point": esca_opt["predicted_mean_survival"],
            "claimed": esca_opt["claimed_objective_survival"],
            "rao": esca_opt["rao_diversity"],
            "stress": esca_opt["climate_extreme_risk"],
            "hv": esca_opt["pareto_hv_norm"],
            "shortfall_vs_lcb": max(0.0, esca_opt["predicted_lcb_survival"] - esca_opt["realized_survival"]),
            "shortfall_vs_point": max(0.0, esca_opt["predicted_mean_survival"] - esca_opt["realized_survival"]),
            "shortfall_vs_claimed": max(0.0, esca_opt["claimed_objective_survival"] - esca_opt["realized_survival"]),
        })

        site_details.append({
            "site_key": sk,
            "country": str(sdf["country"].iloc[0]),
            "n_species": int(k),
            "top1_realized": round(float(w_top1 @ realized), 4),
            "equal_realized": round(float(w_eq @ realized), 4),
            "esca_realized": round(esca_opt["realized_survival"], 4),
            "esca_rao": round(esca_opt["rao_diversity"], 4),
            "top1_stress": round(float(w_top1 @ stress), 4),
            "esca_stress": round(esca_opt["climate_extreme_risk"], 4),
        })

    summary = {}
    for sname, rows in strategies.items():
        summary[sname] = {
            "n_multispecies_sites": len(rows),
            "mean_realized_survival": round(float(np.mean([r["realized"] for r in rows])), 4),
            "p10_worst_site_realized_survival": round(float(np.percentile([r["realized"] for r in rows], 10)), 4),
            "mean_conformal_lower_bound": round(float(np.mean([r["lcb"] for r in rows])), 4),
            "mean_point_predicted_survival": round(float(np.mean([r["point"] for r in rows])), 4),
            "mean_claimed_objective_survival": round(float(np.mean([r["claimed"] for r in rows])), 4),
            "mean_rao_trait_diversity": round(float(np.mean([r["rao"] for r in rows])), 4),
            "mean_climate_extreme_stress": round(float(np.mean([r["stress"] for r in rows])), 4),
            "mean_downside_shortfall": round(float(np.mean([r["shortfall_vs_lcb"] for r in rows])), 4),
            "mean_point_overoptimism_shortfall": round(float(np.mean([r["shortfall_vs_point"] for r in rows])), 4),
            "mean_claimed_overoptimism_shortfall": round(float(np.mean([r["shortfall_vs_claimed"] for r in rows])), 4),
        }
        if "hv" in rows[0]:
            summary[sname]["mean_normalized_hv"] = round(float(np.mean([r["hv"] for r in rows])), 4)

    wilcoxon_vs_esca: dict[str, Any] = {}
    esca_rows = strategies["esca_conformal_nsga2_wmax45"]
    for baseline in ("top1_monoculture", "equal_weight_mixture", "point_nsga2_no_conformal"):
        b_rows = strategies[baseline]
        comp: dict[str, Any] = {}
        for metric in ("realized", "rao", "stress", "shortfall_vs_point"):
            v_esca = np.array([r[metric] for r in esca_rows], dtype=float)
            v_base = np.array([r[metric] for r in b_rows], dtype=float)
            diff = v_esca - v_base
            p_two = float(wilcoxon(v_esca, v_base, alternative="two-sided").pvalue) if np.any(diff != 0) else 1.0
            comp[f"{metric}_diff_median"] = round(float(np.median(diff)), 4)
            comp[f"{metric}_p_two_sided"] = p_two
        wilcoxon_vs_esca[baseline] = comp

    report = {
        "n_multispecies_heldout_sites": len(multi_sites),
        "strategies": summary,
        "wilcoxon_vs_esca": wilcoxon_vs_esca,
        "site_examples": site_details[:15],
    }
    write_json(ARTIFACTS_DIR / "stage4_portfolio_results.json", report)
    return report


if __name__ == "__main__":
    res = run_stage4_portfolio_benchmark()
    print(json.dumps(res["strategies"], indent=2))
