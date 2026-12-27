"""Verify checksums for tracked ESCA processed input datasets."""

from __future__ import annotations

import hashlib
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MANIFEST = ROOT / "ml" / "esca" / "processed_input_manifest.json"


def verify() -> list[str]:
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    errors: list[str] = []
    for relpath, expected in manifest["files"].items():
        path = ROOT / relpath
        if not path.is_file():
            errors.append(f"missing: {relpath}")
            continue
        digest = hashlib.sha256(path.read_bytes()).hexdigest()
        size = path.stat().st_size
        if size != expected["size_bytes"] or digest != expected["sha256"]:
            errors.append(f"mismatch: {relpath}")
    return errors


if __name__ == "__main__":
    failures = verify()
    if failures:
        raise SystemExit("\n".join(failures))
    print(f"Verified {len(json.loads(MANIFEST.read_text(encoding='utf-8'))['files'])} processed input files.")
