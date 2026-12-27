"""Integration and fail-closed unit tests for the ESCA-Restore Flask API (ml/app.py)."""

from __future__ import annotations

import json
import shutil
import tempfile
import unittest
from pathlib import Path

import ml.app as app_module
from ml.esca.esca_inference import RUNTIME_DIR, EscaRuntimeBundle


class TestEscaFlaskApi(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if not app_module.MODELS_READY:
            app_module.initialize_runtime()

    def setUp(self):
        self.client = app_module.app.test_client()

    def test_health_and_accuracy_report_verified_esca_metrics(self):
        resp = self.client.get("/health")
        self.assertEqual(resp.status_code, 200)
        body = resp.get_json()
        self.assertTrue(body["escaReady"])
        self.assertGreaterEqual(body["speciesIndexed"], 700)
        self.assertIn("/esca/screen", body["endpoints"])
        self.assertIn("/esca/predict-survival", body["endpoints"])
        self.assertIn("/esca/optimize-portfolio", body["endpoints"])

        acc = self.client.get("/accuracy")
        self.assertEqual(acc.status_code, 200)
        acc_json = acc.get_json()
        self.assertEqual(acc_json["framework"], "ESCA-Restore")
        self.assertTrue(acc_json["meetsThreshold"])
        self.assertLess(acc_json["stage2Survival"]["spatialBlockWeightedBrier"], 0.08)
        self.assertIsNotNone(acc_json["stage0NonCircular"]["macroF1"])
        self.assertIsNotNone(acc_json["stage0NonCircular"]["conflictDisagreementAuroc"])
        self.assertIsNotNone(acc_json["stage3Conformal90"]["marginalCoverage"])
        self.assertIsNotNone(acc_json["stage4Portfolio"]["meanRealizedSurvival"])

    def test_stage0_screen_and_plantability_conflict_detection(self):
        base_rural = {
            "imperviousScore": 0.05,
            "waterNearby": False,
            "majorRoadNearby": False,
            "buildingNearby": False,
            "industrialNearby": False,
            "residentialNearby": False,
            "elevation": 550.0,
            "slope": 3.5,
            "soil_masked_flag": 0.0,
            "soilPh": 6.5,
            "soilClay": 26.0,
            "soilSand": 42.0,
            "soilSoc": 14.0,
            "soilCec": 15.0,
            "soilBdod": 1.35,
            "clim_ai_fao": 0.80,
            "pc_dem_tri_m": 3.0,
            "pc_dem_tpi_m": 0.2,
        }
        plantable_resp = self.client.post(
            "/esca/screen",
            json={
                **base_rural,
                "esaWorldCoverCode": 10,
                "jrcWaterOccurrence": 0.0,
            },
        )
        self.assertEqual(plantable_resp.status_code, 200)
        p_body = plantable_resp.get_json()
        self.assertGreater(p_body["plantableProbability"], 0.8)
        self.assertEqual(p_body["surfaceType"], "PLANTABLE")

        # Cross-sensor conflict: OSM + Soil + Climate say plantable, WorldCover says water + JRC 92% occurrence
        conflict_resp = self.client.post(
            "/plantability",
            json={
                **base_rural,
                "esaWorldCoverCode": 80,
                "jrcWaterOccurrence": 92.0,
            },
        )
        self.assertEqual(conflict_resp.status_code, 200)
        c_body = conflict_resp.get_json()
        self.assertIn("conflictMassK", c_body)
        self.assertIn("epistemicVacuityTheta", c_body)
        self.assertGreater(c_body["conflictMassK"], p_body["conflictMassK"])
        self.assertGreater(c_body["conflictMassK"], 0.25)
        self.assertEqual(c_body["surfaceType"], "NON_PLANTABLE")

        # Missing SoilGrids urban-mask ambiguity triggers epistemic AUDIT_CONFLICT
        partial_resp = self.client.post(
            "/esca/screen",
            json={
                "imperviousScore": 0.05,
                "waterNearby": False,
                "elevation": 550.0,
                "slope": 3.5,
                "esaWorldCoverCode": 10,
                "jrcWaterOccurrence": 0.0,
            },
        )
        self.assertEqual(partial_resp.status_code, 200)
        self.assertEqual(partial_resp.get_json()["surfaceType"], "UNCERTAIN_AUDIT")

    def test_survival_common_name_and_predict_endpoints(self):
        resp = self.client.post(
            "/esca/predict-survival",
            json={
                "speciesName": "Teak",
                "temperature": 26.5,
                "rainfall": 1350.0,
                "elevation": 320.0,
                "slope": 4.0,
                "durationMonths": 24.0,
            },
        )
        self.assertEqual(resp.status_code, 200)
        body = resp.get_json()
        self.assertEqual(body["speciesResolved"], "Tectona grandis")
        self.assertTrue(body["treegoerMatched"])
        self.assertGreaterEqual(body["conformal90Upper"], body["conformal90Lower"])
        self.assertIn(body["threeWayDecision"], {"RECOMMEND", "DEFER_FIELD_AUDIT", "UNSUITABLE"})

        compat = self.client.post(
            "/predict",
            json={
                "speciesName": "Neem",
                "soilType": "loamy",
                "temperature": 27.0,
                "rainfall": 900.0,
                "slope": 2.0,
                "vegetationIndex": 0.55,
            },
        )
        self.assertEqual(compat.status_code, 200)
        c_json = compat.get_json()
        self.assertEqual(c_json["speciesResolved"], "Azadirachta indica")
        self.assertTrue(0.0 <= c_json["mlScore"] <= 100.0)

    def test_portfolio_optimization_and_regime_clustering(self):
        port = self.client.post(
            "/esca/optimize-portfolio",
            json={
                "temperature": 26.0,
                "rainfall": 1400.0,
                "elevation": 450.0,
                "slope": 5.0,
                "clim_temp_warmest_max_c": 31.0,
                "power_p90_tmax_warmest_c": 31.0,
                "power_p10_precip_mm": 650.0,
                "power_p10_cmi": 0.15,
                "candidateSpecies": [
                    "Tectona grandis",
                    "Azadirachta indica",
                    "Terminalia arjuna",
                    "Dalbergia sissoo",
                    "Shorea robusta",
                    "Syzygium cumini",
                ],
                "wMax": 0.45,
            },
        )
        self.assertEqual(port.status_code, 200)
        p_json = port.get_json()
        self.assertGreater(len(p_json["allocation"]), 1)
        self.assertIn("Dalbergia sissoo", p_json.get("excludedMissingStressSpecies", []))
        total_w = sum(row["weight"] for row in p_json["allocation"])
        self.assertAlmostEqual(total_w, 1.0, places=2)
        for row in p_json["allocation"]:
            self.assertLessEqual(row["weight"], 0.46)

        # Unindexed taxon must ALWAYS defer even inside AOA
        unidx = self.client.post(
            "/esca/predict-survival",
            json={
                "speciesName": "Dalbergia sissoo",
                "temperature": 26.0,
                "rainfall": 1400.0,
                "elevation": 450.0,
                "slope": 5.0,
                "durationMonths": 24.0,
            },
        )
        self.assertEqual(unidx.status_code, 200)
        u_json = unidx.get_json()
        self.assertFalse(u_json["treegoerMatched"])
        self.assertEqual(u_json["threeWayDecision"], "DEFER_FIELD_AUDIT")
        self.assertEqual(u_json.get("decisionReason"), "species_missing_runtime_treegoer_envelope")

        cl = self.client.post(
            "/cluster",
            json={"temperature": 26.0, "rainfall": 1400.0, "slope": 5.0, "vegetationIndex": 0.65},
        )
        self.assertEqual(cl.status_code, 200)
        cl_json = cl.get_json()
        self.assertIn("deMartonneAridity", cl_json)
        self.assertIn("aoaDissimilarityIndex", cl_json)

    def test_portfolio_requires_complete_stress_inputs_and_validates_request(self):
        missing_stress = self.client.post(
            "/esca/optimize-portfolio",
            json={
                "temperature": 26.0,
                "rainfall": 1400.0,
                "elevation": 450.0,
                "slope": 5.0,
                "candidateSpecies": [
                    "Tectona grandis",
                    "Azadirachta indica",
                    "Terminalia arjuna",
                ],
            },
        )
        self.assertEqual(missing_stress.status_code, 422)
        self.assertIn("Insufficient candidate species", missing_stress.get_json()["error"])

        invalid_species = self.client.post(
            "/esca/optimize-portfolio",
            json={"candidateSpecies": "Tectona grandis"},
        )
        self.assertEqual(invalid_species.status_code, 400)

        invalid_cap = self.client.post(
            "/esca/optimize-portfolio",
            json={"candidateSpecies": ["Tectona grandis"], "wMax": -0.1},
        )
        self.assertEqual(invalid_cap.status_code, 400)

    def test_fail_closed_when_runtime_unloaded(self):
        orig_bundle = app_module.esca_bundle
        orig_ready = app_module.MODELS_READY
        try:
            app_module.esca_bundle = None
            app_module.MODELS_READY = False
            resp = self.client.post("/esca/screen", json={"elevation": 100.0})
            self.assertEqual(resp.status_code, 503)
            resp2 = self.client.post(
                "/predict",
                json={"temperature": 25.0, "rainfall": 1000.0, "slope": 2.0, "vegetationIndex": 0.5},
            )
            self.assertEqual(resp2.status_code, 503)
        finally:
            app_module.esca_bundle = orig_bundle
            app_module.MODELS_READY = orig_ready

    def test_runtime_bundle_rejects_corrupted_sha256_manifest(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            tmp_runtime = Path(tmpdir)
            for item in RUNTIME_DIR.iterdir():
                if item.is_file():
                    shutil.copy2(item, tmp_runtime / item.name)
            manifest_path = tmp_runtime / "runtime_manifest.json"
            manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
            self.assertIn("survival_runtime_pack_sha256", manifest)
            self.assertIn("stage0_preprocessors_sha256", manifest)
            self.assertIn("species_db_sha256", manifest)
            manifest["survival_runtime_pack_sha256"] = "0" * 64
            manifest_path.write_text(json.dumps(manifest), encoding="utf-8")
            with self.assertRaises(RuntimeError):
                EscaRuntimeBundle(runtime_dir=tmp_runtime)


if __name__ == "__main__":
    unittest.main()
