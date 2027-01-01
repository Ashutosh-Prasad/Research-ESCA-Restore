"""
build_plantability_dataset_from_osm.py — real (non-synthetic) plantability dataset builder

Goal:
  Produce 8k+ diverse samples for training a plantable vs non-plantable surface classifier.

Non-synthetic guarantee:
  - Every row is the centroid ("center") of a real OpenStreetMap feature returned by Overpass.
  - Labels come from OSM tags (weak supervision, but not fabricated).

Classes (surfaceType):
  BUILDING | ROAD | WATER | URBAN | PLANTABLE

Outputs:
  - plantability_dataset.csv
  - plantability_dataset_provenance.md (regions + queries + endpoints used)

Usage (PowerShell):
  cd ml
  pip install -r requirements.txt
  python build_plantability_dataset_from_osm.py --target 9000 --resume

Troubleshooting:
  - Overpass frequently returns 504/429. This script:
      * retries with backoff
      * rotates endpoints
      * splits large bboxes into smaller tiles on repeated failures
      * writes incrementally so you can resume
"""

from __future__ import annotations

import argparse
import csv
import json
import os
import random
import time
from dataclasses import dataclass
from datetime import datetime, timezone
from typing import Any, Dict, Iterable, List, Tuple

import requests


DEFAULT_OVERPASS_ENDPOINTS = [
    "https://overpass-api.de/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
    "https://overpass.openstreetmap.ru/api/interpreter",
]


@dataclass(frozen=True)
class Region:
    name: str
    # (south, west, north, east)
    bbox: Tuple[float, float, float, float]


# India-focused diversity: coastal, plains, plateau, NE, arid, Himalayan foothills.
REGIONS: List[Region] = [
    Region("Delhi_NCR", (28.40, 76.80, 28.90, 77.50)),
    Region("Mumbai_MH", (18.85, 72.75, 19.35, 73.10)),
    Region("Bengaluru_KA", (12.75, 77.35, 13.20, 77.80)),
    Region("Chennai_TN", (12.85, 80.00, 13.30, 80.35)),
    Region("Kolkata_WB", (22.35, 88.15, 22.75, 88.55)),
    Region("Hyderabad_TS", (17.20, 78.20, 17.60, 78.65)),
    Region("Ahmedabad_GJ", (22.85, 72.40, 23.20, 72.75)),
    Region("Jaipur_RJ", (26.75, 75.60, 27.05, 75.95)),
    Region("Lucknow_UP", (26.70, 80.80, 27.10, 81.15)),
    Region("Patna_BR", (25.45, 85.00, 25.70, 85.25)),
    Region("Guwahati_AS", (26.00, 91.55, 26.30, 91.90)),
    Region("Srinagar_JK", (34.00, 74.65, 34.25, 74.95)),
    Region("Kochi_KL", (9.85, 76.10, 10.15, 76.40)),
    Region("Bhopal_MP", (23.10, 77.20, 23.35, 77.55)),
    Region("Dehradun_UK", (30.20, 77.90, 30.45, 78.20)),
]


QUERY_TEMPLATES: Dict[str, str] = {
    "BUILDING": """
[out:json][timeout:25];
(
  way({s},{w},{n},{e})[building];
  relation({s},{w},{n},{e})[building];
);
out center {limit};
""",
    "ROAD": """
[out:json][timeout:25];
(
  way({s},{w},{n},{e})[highway~"^(motorway|trunk|primary|secondary|tertiary)$"];
  relation({s},{w},{n},{e})[highway~"^(motorway|trunk|primary|secondary|tertiary)$"];
);
out center {limit};
""",
    "WATER": """
[out:json][timeout:25];
(
  way({s},{w},{n},{e})[natural=water];
  relation({s},{w},{n},{e})[natural=water];
  way({s},{w},{n},{e})[waterway];
  relation({s},{w},{n},{e})[waterway];
  way({s},{w},{n},{e})[natural=wetland];
  relation({s},{w},{n},{e})[natural=wetland];
);
out center {limit};
""",
    "URBAN": """
[out:json][timeout:25];
(
  way({s},{w},{n},{e})[landuse~"^(residential|industrial|commercial|construction|retail)$"];
  relation({s},{w},{n},{e})[landuse~"^(residential|industrial|commercial|construction|retail)$"];
);
out center {limit};
""",
    "PLANTABLE": """
[out:json][timeout:25];
(
  way({s},{w},{n},{e})[landuse~"^(farmland|orchard|vineyard|plant_nursery|meadow|grass|forest)$"];
  relation({s},{w},{n},{e})[landuse~"^(farmland|orchard|vineyard|plant_nursery|meadow|grass|forest)$"];
  way({s},{w},{n},{e})[natural~"^(wood|scrub|grassland)$"];
  relation({s},{w},{n},{e})[natural~"^(wood|scrub|grassland)$"];
);
out center {limit};
""",
}


def build_query(kind: str, bbox: Tuple[float, float, float, float], limit: int) -> str:
    s, w, n, e = bbox
    return QUERY_TEMPLATES[kind].format(s=s, w=w, n=n, e=e, limit=limit)


def fetch_overpass(query: str, session: requests.Session, endpoint: str, max_retries: int = 8) -> Dict[str, Any]:
    delay = 2.0
    for attempt in range(max_retries):
        try:
            r = session.post(endpoint, data={"data": query}, timeout=90)
            if r.status_code in (429, 502, 503, 504) or r.status_code >= 500:
                raise RuntimeError(f"Overpass status={r.status_code}")
            r.raise_for_status()
            return r.json()
        except Exception:
            if attempt == max_retries - 1:
                raise
            time.sleep(delay + random.random())
            delay = min(45.0, delay * 1.8)


def iter_elements(payload: Dict[str, Any]) -> Iterable[Dict[str, Any]]:
    els = payload.get("elements") or []
    for e in els:
        if isinstance(e, dict):
            yield e


def element_center(e: Dict[str, Any]) -> Tuple[float, float] | None:
    c = e.get("center")
    if isinstance(c, dict) and "lat" in c and "lon" in c:
        return float(c["lat"]), float(c["lon"])
    if "lat" in e and "lon" in e:
        return float(e["lat"]), float(e["lon"])
    return None


def split_bbox(bbox: Tuple[float, float, float, float]) -> List[Tuple[float, float, float, float]]:
    s, w, n, e = bbox
    mid_lat = (s + n) / 2.0
    mid_lng = (w + e) / 2.0
    return [
        (s, w, mid_lat, mid_lng),
        (s, mid_lng, mid_lat, e),
        (mid_lat, w, n, mid_lng),
        (mid_lat, mid_lng, n, e),
    ]


def bbox_span_km(bbox: Tuple[float, float, float, float]) -> float:
    s, w, n, e = bbox
    dlat = abs(n - s) * 111.0
    dlng = abs(e - w) * 111.0
    return max(dlat, dlng)


def load_seen_from_existing_csv(path: str) -> Tuple[set, Dict[str, int]]:
    seen = set()
    counts = {"BUILDING": 0, "ROAD": 0, "WATER": 0, "URBAN": 0, "PLANTABLE": 0}
    if not os.path.exists(path):
        return seen, counts

    with open(path, "r", encoding="utf-8", newline="") as f:
        r = csv.DictReader(f)
        for row in r:
            osm_type = row.get("osm_type")
            osm_id = row.get("osm_id")
            if osm_type and osm_id:
                try:
                    seen.add((osm_type, int(osm_id)))
                except Exception:
                    pass
            st = (row.get("surfaceType") or "").strip().upper()
            if st in counts:
                counts[st] += 1
    return seen, counts


def append_rows_csv(path: str, fieldnames: List[str], rows: List[Dict[str, Any]]) -> None:
    exists = os.path.exists(path)
    with open(path, "a", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=fieldnames)
        if not exists:
            w.writeheader()
        for r in rows:
            w.writerow(r)


def write_provenance_md(path: str, endpoints: List[str], target: int, per_kind_target: Dict[str, int]) -> None:
    lines: List[str] = []
    lines.append("# Plantability Dataset Provenance\n\n")
    lines.append("## Source\n")
    lines.append("- Primary: OpenStreetMap via Overpass API.\n")
    lines.append(f"- Endpoints (rotated): {json.dumps(endpoints)}\n")
    lines.append("- Samples: centroids of real OSM ways/relations (using `out center`).\n\n")
    lines.append("## Labels\n")
    lines.append("- `surfaceType` derived from OSM tags (weak supervision).\n")
    lines.append("- Classes: BUILDING, ROAD, WATER, URBAN, PLANTABLE.\n\n")
    lines.append("## Target Size\n")
    lines.append(f"- Target rows: {target}\n")
    lines.append(f"- Per-class targets: {json.dumps(per_kind_target)}\n\n")
    lines.append("## Regions\n")
    for r in REGIONS:
        lines.append(f"- {r.name}: bbox={r.bbox}\n")
    lines.append("\n## Overpass Query Templates\n")
    for k, q in QUERY_TEMPLATES.items():
        lines.append(f"\n### {k}\n```overpass\n{q.strip()}\n```\n")
    with open(path, "w", encoding="utf-8") as f:
        f.write("".join(lines))


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--target", type=int, default=9000, help="Target rows (must be >= 8000)")
    ap.add_argument("--out", default="plantability_dataset.csv")
    ap.add_argument("--limit", type=int, default=250, help="Per-request Overpass limit")
    ap.add_argument("--resume", action="store_true", help="Resume from existing CSV")
    ap.add_argument("--sleep", type=float, default=0.8, help="Sleep seconds between requests")
    ap.add_argument("--overpass", action="append", default=[], help="Override Overpass endpoint (repeatable)")
    args = ap.parse_args()

    target = int(args.target)
    if target < 8000:
        raise SystemExit("target must be >= 8000")

    endpoints = args.overpass if args.overpass else DEFAULT_OVERPASS_ENDPOINTS

    kinds = ["BUILDING", "ROAD", "WATER", "URBAN", "PLANTABLE"]
    per_kind_target = {k: target // len(kinds) for k in kinds}
    per_kind_target["PLANTABLE"] += target - sum(per_kind_target.values())

    root = os.path.dirname(__file__)
    out_path = os.path.join(root, args.out)
    prov_path = os.path.join(root, "plantability_dataset_provenance.md")
    write_provenance_md(prov_path, endpoints, target, per_kind_target)

    fieldnames = [
        "lat", "lng", "surfaceType",
        "osm_type", "osm_id", "tags_json",
        "query_kind", "region_name", "bbox",
        "fetched_at_utc", "source",
        "waterNearby", "majorRoadNearby", "buildingNearby", "industrialNearby", "residentialNearby",
        "imperviousScore", "plantableLabel",
    ]

    seen: set = set()
    counts = {k: 0 for k in kinds}

    if args.resume and os.path.exists(out_path):
        seen, existing_counts = load_seen_from_existing_csv(out_path)
        for k in kinds:
            counts[k] = existing_counts.get(k, 0)

    session = requests.Session()
    fetched_at = datetime.now(timezone.utc).isoformat()

    # Task queue items: (region_name, kind, bbox, limit, depth)
    region_cycle = list(REGIONS)
    random.shuffle(region_cycle)
    tasks: List[Tuple[str, str, Tuple[float, float, float, float], int, int]] = []
    for region in region_cycle:
        for kind in kinds:
            tasks.append((region.name, kind, region.bbox, int(args.limit), 0))

    endpoint_idx = 0
    safety = 0

    while tasks and any(counts[k] < per_kind_target[k] for k in kinds) and safety < 100_000:
        safety += 1
        region_name, kind, bbox, limit, depth = tasks.pop(0)
        if counts[kind] >= per_kind_target[kind]:
            continue

        endpoint = endpoints[endpoint_idx % len(endpoints)]
        endpoint_idx += 1

        q = build_query(kind, bbox, limit)
        try:
            payload = fetch_overpass(q, session, endpoint)
        except Exception:
            span = bbox_span_km(bbox)
            if depth < 5 and span > 6.0:
                for b in split_bbox(bbox):
                    tasks.append((region_name, kind, b, max(60, int(limit * 0.6)), depth + 1))
            time.sleep(min(10.0, args.sleep + 1.5))
            continue

        batch: List[Dict[str, Any]] = []
        for e in iter_elements(payload):
            osm_type = str(e.get("type") or "")
            osm_id = e.get("id")
            if not osm_type or osm_id is None:
                continue

            try:
                key = (osm_type, int(osm_id))
            except Exception:
                continue
            if key in seen:
                continue

            center = element_center(e)
            if center is None:
                continue

            tags = e.get("tags") or {}
            if not isinstance(tags, dict):
                tags = {}

            water_near = 1 if kind == "WATER" else 0
            road_near = 1 if kind == "ROAD" else 0
            building_near = 1 if kind == "BUILDING" else 0
            industrial_near = 0
            residential_near = 0
            if kind == "URBAN":
                lu = str(tags.get("landuse") or "").lower()
                if lu in ("industrial", "commercial", "construction", "retail"):
                    industrial_near = 1
                if lu == "residential":
                    residential_near = 1
                if industrial_near == 0 and residential_near == 0:
                    residential_near = 1

            imperv = 0.0
            if residential_near:
                imperv += 0.4
            if industrial_near:
                imperv += 0.5
            if building_near:
                imperv += 0.5
            if road_near:
                imperv += 0.5
            if water_near:
                imperv += 0.1
            imperv = min(1.0, imperv)

            plantable_label = 1 if kind == "PLANTABLE" else 0

            batch.append({
                "lat": center[0],
                "lng": center[1],
                "surfaceType": kind,
                "osm_type": osm_type,
                "osm_id": int(osm_id),
                "tags_json": json.dumps(tags, ensure_ascii=False),
                "query_kind": kind,
                "region_name": region_name,
                "bbox": json.dumps(bbox),
                "fetched_at_utc": fetched_at,
                "source": "OSM_OVERPASS",
                "waterNearby": water_near,
                "majorRoadNearby": road_near,
                "buildingNearby": building_near,
                "industrialNearby": industrial_near,
                "residentialNearby": residential_near,
                "imperviousScore": imperv,
                "plantableLabel": plantable_label,
            })
            seen.add(key)
            counts[kind] += 1
            if counts[kind] >= per_kind_target[kind]:
                break

        if batch:
            append_rows_csv(out_path, fieldnames, batch)

        time.sleep(args.sleep)

    total = sum(counts.values())
    if total < 8000:
        raise SystemExit(f"Only collected {total} rows. Rerun later with --resume; Overpass is unstable.")

    print("✓ wrote", out_path, "rows=", min(target, total), "counts=", counts)
    print("✓ wrote", prov_path)


if __name__ == "__main__":
    main()

