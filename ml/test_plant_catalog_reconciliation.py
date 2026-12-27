"""Checks consistency and provenance labels for the application plant catalogs."""

from __future__ import annotations

import csv
import json
import unittest
from pathlib import Path

from ml.esca.fetch_remote_datasets import treegoer_matched_catalog_names


ROOT = Path(__file__).resolve().parents[1]
CATALOG_JSON = ROOT / "data" / "indian_plantation_species_catalog.json"
CATALOG_CSV = ROOT / "data" / "indian_plantation_species_catalog.csv"
PLANT_FIELDS = ("min_temperature", "max_temperature", "min_rainfall", "max_rainfall")


class PlantCatalogReconciliationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.catalog = json.loads(CATALOG_JSON.read_text(encoding="utf-8"))
        with CATALOG_CSV.open("r", encoding="utf-8-sig", newline="") as fh:
            cls.csv_rows = list(csv.DictReader(fh))
        cls.csv_by_name = {row["scientific_name"]: row for row in cls.csv_rows}

    def test_json_and_csv_have_same_taxa_and_climate_values(self) -> None:
        self.assertEqual(len(self.catalog), 165)
        self.assertEqual(len(self.csv_rows), 165)
        self.assertEqual(len(self.csv_by_name), len(self.csv_rows))
        self.assertEqual({row["scientific_name"] for row in self.catalog}, set(self.csv_by_name))
        for row in self.catalog:
            csv_row = self.csv_by_name[row["scientific_name"]]
            self.assertIsNone(row.get("authoritative_source"), row["scientific_name"])
            self.assertEqual(csv_row.get("authoritative_source", ""), "", row["scientific_name"])
            for field in PLANT_FIELDS:
                self.assertEqual(float(row[field]), float(csv_row[field]), (row["scientific_name"], field))

    def test_only_treegoer_matched_catalog_names_enter_taxonomy_union(self) -> None:
        names = treegoer_matched_catalog_names(self.catalog)
        self.assertEqual(len(names), 145)
        unmatched = {row["scientific_name"] for row in self.catalog if not row.get("treegoer_matched")}
        self.assertTrue(unmatched.isdisjoint(names))

    def test_csv_export_matches_all_flattened_json_fields(self) -> None:
        list_fields = {
            "agro_climatic_zones",
            "primary_regions",
            "soil_types",
            "ecological_roles",
            "major_drives",
            "zone_names",
        }
        numeric_fields = set(PLANT_FIELDS) | {
            "max_slope", "plant_spacing", "row_spacing", "yield_factor"
        }
        for row in self.catalog:
            exported = self.csv_by_name[row["scientific_name"]]
            for field, expected in row.items():
                if field == "treegoer_envelope":
                    self.assertNotIn(field, exported)
                elif field in list_fields:
                    actual = [part for part in exported[field].split(";") if part]
                    self.assertEqual(actual, [str(value) for value in expected], (row["scientific_name"], field))
                elif field in numeric_fields:
                    self.assertAlmostEqual(float(exported[field]), float(expected), places=8, msg=(row["scientific_name"], field))
                elif field == "treegoer_matched":
                    self.assertEqual(exported[field].lower(), str(expected).lower(), row["scientific_name"])
                elif field == "authoritative_source":
                    self.assertEqual(exported[field], expected or "", row["scientific_name"])
                else:
                    self.assertEqual(exported[field], str(expected), (row["scientific_name"], field))

    def test_treegoer_ranges_are_derived_and_unmatched_rows_are_marked(self) -> None:
        matched = [row for row in self.catalog if row.get("treegoer_matched")]
        unmatched = [row for row in self.catalog if not row.get("treegoer_matched")]
        self.assertEqual(len(matched), 145)
        self.assertEqual(len(unmatched), 20)
        for row in matched:
            env = row["treegoer_envelope"]
            tmin = round(min(float(env["bio06_q05"]), float(env["bio01_q05"])), 1)
            tmax = round(max(float(env["bio05_q95"]), float(env["bio01_q95"]), tmin + 2.0), 1)
            rmin = round(float(env["bio12_q05"]), 0)
            rmax = round(max(float(env["bio12_q95"]), rmin + 50.0), 0)
            self.assertEqual((row["min_temperature"], row["max_temperature"], row["min_rainfall"], row["max_rainfall"]), (tmin, tmax, rmin, rmax))
        for row in unmatched:
            self.assertIsNone(row.get("authoritative_source"))
            self.assertIn("not independently verified", row.get("envelope_provenance", ""))


if __name__ == "__main__":
    unittest.main()
