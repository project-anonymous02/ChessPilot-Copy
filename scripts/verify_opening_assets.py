#!/usr/bin/env python3
"""Independently verify generated opening assets match the Android runtime paths."""
import gzip
import hashlib
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CATALOG = ROOT / "app/src/main/assets/openings/opening_catalog.json.gz"
ASSET_ROOT = ROOT / "app/build/generated/assets"
VARIATIONS = ASSET_ROOT / "opening_variation"
MANIFEST = VARIATIONS / "manifest.json"


def fail(message: str) -> None:
    raise SystemExit(f"OPENING ASSET VERIFICATION FAILED: {message}")


def main() -> None:
    if not CATALOG.is_file():
        fail(f"catalog gzip missing: {CATALOG}")
    try:
        with gzip.open(CATALOG, "rt", encoding="utf-8") as stream:
            catalog = json.load(stream)
    except Exception as exc:
        fail(f"catalog gzip/JSON cannot be decoded: {exc}")

    entries = catalog.get("entries")
    if not isinstance(entries, list) or not entries:
        fail("catalog has no entries")

    expected: dict[str, set[str]] = {}
    for entry in entries:
        if not isinstance(entry, dict) or not entry.get("id") or not entry.get("name"):
            fail("catalog contains an entry without id/name")
        family = str(entry.get("family") or entry["name"])
        shard = hashlib.sha256(family.encode("utf-8")).hexdigest()[:24]
        expected.setdefault(shard, set()).add(str(entry["id"]))

    if not MANIFEST.is_file():
        fail(f"generator manifest missing at expected runtime root: {MANIFEST}")
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    if manifest.get("validLines", 0) <= 0:
        fail("generator manifest reports zero valid opening lines")
    if manifest.get("familyShards") != len(expected):
        fail(f"manifest familyShards={manifest.get('familyShards')} but catalog expects {len(expected)}")

    found_ids: set[str] = set()
    for shard, catalog_ids in expected.items():
        # Must match OpeningRepository.loadFamilyShard(): openings/opening_variation/<hash>.json.gz
        asset = VARIATIONS / f"{shard}.json.gz"
        if not asset.is_file():
            fail(f"runtime shard path missing: {asset.relative_to(ROOT)}")
        try:
            with gzip.open(asset, "rt", encoding="utf-8") as stream:
                lines = json.load(stream)
        except Exception as exc:
            fail(f"cannot decode shard {asset.name}: {exc}")
        if not isinstance(lines, list) or not lines:
            fail(f"shard {asset.name} is empty or not a list")
        for line in lines:
            line_id = str(line.get("id", ""))
            positions = line.get("positions")
            if not line_id or not isinstance(positions, list) or not positions:
                fail(f"malformed generated line in {asset.name}")
            for position in positions:
                if not isinstance(position.get("fenKey"), str) or not isinstance(position.get("nextMoveUci"), str):
                    fail(f"malformed position in line {line_id}")
            found_ids.add(line_id)

    missing_ids = {str(e["id"]) for e in entries} - found_ids
    if missing_ids:
        fail(f"{len(missing_ids)} catalog entries have no generated legal path; examples={sorted(missing_ids)[:5]}")

    packaged_runtime_path = ASSET_ROOT / "opening_variation"
    if not packaged_runtime_path.is_dir():
        fail("Android assets source root does not contain opening_variation/")
    print(f"OPENING ASSET VERIFICATION PASS: {len(entries)} catalog entries, {len(expected)} shards, {len(found_ids)} generated paths")
    print(f"Runtime asset path verified: opening_variation/<sha256-family>.json.gz")


if __name__ == "__main__":
    main()
