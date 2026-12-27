"""Unit tests for textbook geophysical, bioclimatic, and niche-margin math in ml/esca."""

from __future__ import annotations

import math
import unittest

from ml.esca.terrain_climate_math import (
    cmi_willmott,
    de_martonne_aridity,
    dem_stencil_metrics,
    fao56_et0_day_mm,
    fao_aridity_index,
    haversine_km,
    standardized_niche_margin,
    wilson_score_interval,
)


class EscaMathTest(unittest.TestCase):
    def test_flat_dem_has_zero_slope_and_tri(self):
        z_flat = [[100.0, 100.0, 100.0], [100.0, 100.0, 100.0], [100.0, 100.0, 100.0]]
        res = dem_stencil_metrics(z_flat, center_lat_deg=0.0, step_deg=0.0008333333)
        self.assertAlmostEqual(res["horn_slope_deg"], 0.0, places=6)
        self.assertAlmostEqual(res["riley_tri_m"], 0.0, places=6)
        self.assertAlmostEqual(res["tpi_m"], 0.0, places=6)

    def test_tilted_plane_horn_slope_matches_analytic_gradient(self):
        # Rise 10 m per pixel eastwards on equator with 100 m pixel width -> ~5.71 deg slope, East aspect? Wait: rises East => faces West (270 deg)
        step_deg = 100.0 / (6371000.0 * math.pi / 180.0)
        z_east_rise = [
            [0.0, 10.0, 20.0],
            [0.0, 10.0, 20.0],
            [0.0, 10.0, 20.0],
        ]
        res = dem_stencil_metrics(z_east_rise, center_lat_deg=0.0, step_deg=step_deg)
        expected_slope = math.degrees(math.atan(10.0 / 100.0))
        self.assertAlmostEqual(res["horn_slope_deg"], expected_slope, places=3)
        self.assertGreater(res["riley_tri_m"], 0.0)

    def test_cmi_willmott_bounded_in_minus_one_to_one(self):
        self.assertAlmostEqual(cmi_willmott(1000.0, 500.0), 0.5, places=6)
        self.assertAlmostEqual(cmi_willmott(375.0, 500.0), -0.25, places=6)
        self.assertAlmostEqual(cmi_willmott(500.0, 500.0), 0.0, places=6)
        self.assertAlmostEqual(de_martonne_aridity(1000.0, 15.0), 40.0, places=6)
        self.assertAlmostEqual(fao_aridity_index(1200.0, 800.0), 1.5, places=6)

    def test_niche_margin_and_tail_exceedance(self):
        z, tail, in90 = standardized_niche_margin(
            site_val=30.0, q25=20.0, q50=24.0, q75=28.0, q05=16.0, q95=29.0
        )
        self.assertAlmostEqual(z, 0.75, places=6)
        self.assertAlmostEqual(tail, 0.125, places=6)
        self.assertEqual(in90, 0.0)

    def test_haversine_and_wilson_interval(self):
        dist = haversine_km(12.9716, 77.5946, 13.0827, 80.2707)
        self.assertTrue(280.0 < dist < 305.0)
        lo, hi = wilson_score_interval(2496, 2496)
        self.assertGreater(lo, 0.998)
        self.assertEqual(hi, 1.0)
        # Standard tropical summer ET0 (~4 to 7 mm/day)
        et0 = fao56_et0_day_mm(13.0, 105, 28.0, 34.0, 22.0, 55.0, 22.0, 2.2, elev_m=900.0)
        self.assertTrue(3.5 <= et0 <= 8.0)


if __name__ == "__main__":
    unittest.main()
