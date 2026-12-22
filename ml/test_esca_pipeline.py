"""Unit tests verifying ESCA-Restore Stage 0-4 mathematical invariants and zero-leakage rules."""

from __future__ import annotations

import unittest

import numpy as np
import pandas as pd
import torch

from ml.esca.stage0_evidential_dst import (
    EvidentialNeuralDST,
    combine_dempster_pair,
    evidential_dirichlet_loss,
    prepare_channel_tensors,
)
from ml.esca.stage2_survival_models import clean_species_re_series, compute_survival_metrics, prepare_fold_matrices
from ml.esca.stage3_aoa_conformal import (
    finite_sample_conformal_quantile,
    fit_aoa,
    fit_esca_conformal_calibrator,
    predict_esca_conformal_bounds,
    score_aoa,
)
from ml.esca.stage4_portfolio_opt import solve_site_portfolio_nsga2


class EscaPipelineInvariantsTest(unittest.TestCase):
    def test_dempster_combination_total_mass_unity_and_conflict(self):
        # Conflicting singletons: m1=[0.9, 0.0, 0.1], m2=[0.0, 0.9, 0.1] -> high conflict 0.81
        bpa1 = torch.tensor([[0.9, 0.0, 0.1]], dtype=torch.float32)
        bpa2 = torch.tensor([[0.0, 0.9, 0.1]], dtype=torch.float32)
        fused, k = combine_dempster_pair(bpa1, bpa2, conflict_to_ignorance=False)
        self.assertAlmostEqual(float(k[0]), 0.81, places=5)
        self.assertAlmostEqual(float(fused.sum(dim=-1)[0]), 1.0, places=5)

        # Ignorance redistribution puts conflict mass into m(Theta)
        fused_red, _ = combine_dempster_pair(bpa1, bpa2, conflict_to_ignorance=True)
        self.assertGreater(float(fused_red[0, 2]), float(fused[0, 2]))
        self.assertAlmostEqual(float(fused_red.sum(dim=-1)[0]), 1.0, places=5)

    def test_evidential_neural_dst_forward_and_loss(self):
        dims = {"osm": 4, "eo_stac": 4}
        model = EvidentialNeuralDST(dims, hidden_dim=8)
        x_in = {"osm": torch.randn(10, 4), "eo_stac": torch.randn(10, 4)}
        y = torch.randint(0, 2, (10,))
        out = model(x_in)
        self.assertEqual(out["fused_bpa"].shape, (10, 3))
        self.assertTrue(torch.allclose(out["fused_bpa"].sum(dim=-1), torch.ones(10), atol=1e-4))
        loss = evidential_dirichlet_loss(out["alpha"], y, kl_weight=0.1)
        loss.backward()
        for p in model.parameters():
            if p.requires_grad:
                self.assertIsNotNone(p.grad)

    def test_stage0_and_stage2_preprocess_isolate_test_folds(self):
        df = pd.DataFrame({
            "imperviousScore": [0.1, 0.2, 0.3, 0.4, 999.0],
            "waterNearby": [0, 0, 1, 0, 1],
            "majorRoadNearby": [0, 1, 0, 0, 1],
            "buildingNearby": [0, 0, 0, 1, 1],
            "industrialNearby": [0, 0, 0, 0, 1],
            "residentialNearby": [0, 0, 0, 0, 1],
            "wc_is_builtup": [0, 0, 0, 1, 1],
            "soil_phh2o_mean": [6.5, np.nan, 7.0, 6.8, 12.0],
            "pc_dem_elev_m": [100.0, 120.0, 140.0, 160.0, 8000.0],
        })
        tr_idx = np.array([0, 1, 2, 3])
        te_idx = np.array([4])
        x_tr, x_te, pack = prepare_channel_tensors(df, tr_idx, te_idx)
        # Train mean for imperviousScore is 0.25 -> untouched by test extreme value 999.0
        self.assertAlmostEqual(float(pack.scalers["osm"].mean_[0]), 0.25, places=5)
        self.assertGreater(float(x_te["osm"][0, 0]), 100.0)

        df2 = pd.DataFrame({
            "log_duration_months": [1.0, 2.0, 2.5, 3.0, 100.0],
            "duration_months": [2.0, 6.0, 12.0, 20.0, 999.0],
            "disturbance": ["LG", "F", "AG", "LG", "NEW_UNSEEN"],
            "forest_condition": ["open_degraded", "open_degraded", "forest_enrichment", "open_degraded", "open_degraded"],
            "niche_tail_bio05": [0.0, 0.2, 0.5, 1.0, np.nan],
        })
        xm_tr, xm_te, names, mono = prepare_fold_matrices(df2, tr_idx, te_idx, include_groups=("exposure", "treegoer_margins"))
        self.assertEqual(xm_tr.shape[1], xm_te.shape[1])
        self.assertEqual(mono[names.index("niche_tail_bio05")], -1)
        self.assertEqual(mono[names.index("duration_months")], 0)
        # Test-only NaNs must never add missingness columns based on held-out test rows
        self.assertNotIn("isna_niche_tail_bio05", names)

        sp_df = pd.DataFrame({
            "study": ["StudyA", "StudyB", "StudyA"],
            "species_canonical": ["", "", "Tectona grandis"],
        })
        cleaned_sp = clean_species_re_series(sp_df)
        self.assertEqual(cleaned_sp.iloc[2], "Tectona grandis")
        self.assertNotEqual(cleaned_sp.iloc[0], cleaned_sp.iloc[1])

    def test_aoa_conformal_and_nsga2_portfolio_constraints(self):
        rng = np.random.default_rng(7)
        x_tr = rng.normal(loc=0.0, scale=1.0, size=(60, 4))
        x_ood = rng.normal(loc=8.0, scale=1.0, size=(10, 4))
        aoa = fit_aoa(x_tr, np.array([0.5, 0.3, 0.1, 0.1]))
        _, inside_tr_dist = score_aoa(aoa, x_tr[:10])
        _, inside_ood = score_aoa(aoa, x_ood)
        self.assertTrue(inside_tr_dist.mean() >= 0.8)
        self.assertFalse(bool(inside_ood.any()))

        # Group-masked AOA with identical within-site replicates must keep threshold strictly positive
        x_dup = np.vstack([x_tr[:10], x_tr[:10], x_tr[:10]])
        grp_dup = np.array([f"site_{i % 10}" for i in range(30)])
        aoa_dup = fit_aoa(x_dup, np.array([0.5, 0.3, 0.1, 0.1]), groups=grp_dup)
        self.assertGreater(aoa_dup.train_di_threshold, 0.1)

        q = finite_sample_conformal_quantile(np.linspace(0.0, 1.0, 100), alpha=0.10)
        self.assertTrue(0.89 <= q <= 0.92)

        # Exact finite-sample ceil((n+1)(1-alpha)) order-statistic checks
        self.assertEqual(finite_sample_conformal_quantile(np.arange(1, 20, dtype=float), alpha=0.10), 18.0)
        self.assertEqual(finite_sample_conformal_quantile(np.arange(1, 100, dtype=float), alpha=0.10), 90.0)
        self.assertEqual(finite_sample_conformal_quantile(np.arange(1, 101, dtype=float), alpha=0.10), 91.0)
        self.assertEqual(finite_sample_conformal_quantile(np.arange(1, 2570, dtype=float), alpha=0.10), 2313.0)
        self.assertEqual(finite_sample_conformal_quantile(np.arange(1, 6, dtype=float), alpha=0.05), float("inf"))

        # Nested-CV conformal calibrator with normalized AOA DI ratio
        cal = fit_esca_conformal_calibrator(
            y_cal=np.clip(0.65 + rng.normal(0.0, 0.12, 80), 0.0, 1.0),
            p_cal=np.full(80, 0.65),
            std_cal=np.full(80, 0.15),
            di_cal=rng.uniform(0.3, 1.4, 80),
            aoa_threshold=1.0,
            dur_cal=np.full(80, 24.0),
            cal_groups=np.array([f"blk_{i % 4}" for i in range(80)]),
            alpha=0.10,
        )
        lo_b, hi_b = predict_esca_conformal_bounds(
            cal,
            p_query=np.array([0.70]),
            std_query=np.array([0.15]),
            di_query=np.array([0.80]),
            dur_query=np.array([24.0]),
        )
        self.assertTrue(0.0 <= float(lo_b[0]) <= float(hi_b[0]) <= 1.0)

        site_df = pd.DataFrame({
            "species_canonical": ["Sp A", "Sp B", "Sp C", "Sp D", "Sp E"],
            "conformal90_lower": [0.70, 0.62, 0.55, 0.45, 0.30],
            "pred_esca_gpboost_betabinomial": [0.80, 0.72, 0.66, 0.55, 0.42],
            "survival_prop": [0.78, 0.74, 0.65, 0.52, 0.40],
            "w_meanWD": [0.55, 0.72, 0.48, 0.65, 0.80],
            "is_n_fixing_family": [0, 1, 0, 1, 0],
            "bio01_breadth_pct": [15.0, 22.0, 18.0, 25.0, 12.0],
            "bio12_breadth_pct": [20.0, 30.0, 25.0, 18.0, 15.0],
            "niche_z_bio05": [0.2, -0.4, 0.8, 0.1, 1.2],
            "niche_z_bio12": [-0.1, 0.3, -0.5, 0.4, -0.9],
            "extreme_p90_heat_exceed": [0.1, 0.0, 0.4, 0.1, 0.9],
            "extreme_p10_dry_exceed": [0.2, 0.1, 0.3, 0.0, 0.8],
            "extreme_p10_cmi_exceed": [0.1, 0.0, 0.2, 0.0, 0.7],
        })
        res = solve_site_portfolio_nsga2(site_df, w_max=0.40, seed=42)
        w = res["weights"]
        self.assertAlmostEqual(float(np.sum(w)), 1.0, places=5)
        self.assertLessEqual(float(np.max(w)), 0.400001)
        self.assertGreater(res["rao_diversity"], 0.0)

        met = compute_survival_metrics(np.array([0.8, 0.4, 0.6]), np.array([0.75, 0.45, 0.55]), np.array([10.0, 20.0, 15.0]))
        self.assertLess(met["weighted_brier"], 0.01)

    def test_stage0_mask_free_and_stage4_no_zero_stress_imputation(self):
        df = pd.DataFrame({
            "imperviousScore": [0.1, 0.2, 0.3, 0.4, 0.5],
            "soil_phh2o_mean": [6.5, np.nan, 7.0, 6.8, np.nan],
        })
        tr_idx = np.array([0, 1, 2, 3])
        te_idx = np.array([4])
        x_tr, x_te, _ = prepare_channel_tensors(
            df,
            tr_idx,
            te_idx,
            channel_specs={"osm": ["imperviousScore"], "soil_uncertainty": ["soil_phh2o_mean"]},
            no_missing_flag_channels={"soil_uncertainty"},
        )
        # Soil channel has 1 standardized column and ZERO NaN missingness indicator columns
        self.assertEqual(x_tr["soil_uncertainty"].shape[1], 1)
        self.assertEqual(x_te["soil_uncertainty"].shape[1], 1)

        bad_df = pd.DataFrame({
            "species_canonical": ["Sp A", "Sp B", "Sp C"],
            "conformal90_lower": [0.7, 0.6, 0.5],
            "pred_esca_gpboost_betabinomial": [0.8, 0.7, 0.6],
            "survival_prop": [0.75, 0.68, 0.55],
            "w_meanWD": [0.5, 0.6, 0.7],
            "is_n_fixing_family": [0, 1, 0],
            "bio01_breadth_pct": [15.0, 20.0, 18.0],
            "bio12_breadth_pct": [20.0, 25.0, 22.0],
            "niche_z_bio05": [0.1, -0.2, 0.3],
            "niche_z_bio12": [0.0, 0.2, -0.1],
            "extreme_p90_heat_exceed": [0.1, np.nan, 0.2],
            "extreme_p10_dry_exceed": [0.1, 0.0, 0.2],
            "extreme_p10_cmi_exceed": [0.0, 0.1, 0.1],
        })
        with self.assertRaises(ValueError):
            solve_site_portfolio_nsga2(bad_df, w_max=0.45, seed=42)

    def test_holm_bonferroni_stepdown_adjustment(self):
        from ml.esca.stage2_survival_models import _holm_bonferroni
        adj = _holm_bonferroni({"a": 0.01, "b": 0.04, "c": 0.03, "d": 0.20})
        self.assertAlmostEqual(adj["a"], 0.04, places=12)
        self.assertAlmostEqual(adj["c"], 0.09, places=12)
        self.assertAlmostEqual(adj["b"], 0.09, places=12)
        self.assertAlmostEqual(adj["d"], 0.20, places=12)


if __name__ == "__main__":
    unittest.main()
