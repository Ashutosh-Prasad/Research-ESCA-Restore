from __future__ import annotations

import json
import unittest
from pathlib import Path


class SourceManifestTest(unittest.TestCase):
    def test_public_source_terms_and_attributions_are_recorded(self) -> None:
        manifest = json.loads(
            (Path(__file__).parent / "esca" / "source_manifest.json").read_text(encoding="utf-8")
        )
        records = manifest["records"]
        by_key = {record.get("key", record.get("dataset")): record for record in records}
        self.assertEqual(
            by_key["banin_2023"]["required_attribution"],
            "Contains data supplied by UK Centre for Ecology & Hydrology.",
        )
        self.assertIn("ODbL 1.0", by_key["osm_plantability_proxy"]["required_attribution"])
        self.assertIn("worldcover", by_key["esa_worldcover_2021_v200"]["required_attribution"].lower())
        self.assertIn("10.1038/nature20584", by_key["jrc_global_surface_water_v1_4"]["required_attribution"])


if __name__ == "__main__":
    unittest.main()
