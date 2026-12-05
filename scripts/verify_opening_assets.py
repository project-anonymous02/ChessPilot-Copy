#!/usr/bin/env python3
"""Verify source GZIP, generated shards, and the exact assets inside app-debug.apk."""
import gzip
import hashlib
import json
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CATALOG_GZ = ROOT / "app/src/main/assets/openings/opening_catalog.json.gz"
ASSET_ROOT = ROOT / "app/build/generated/assets"
VARIATIONS = ASSET_ROOT / "opening_variation"
MANIFEST = VARIATIONS / "manifest.json"
APK = ROOT / "app/build/outputs/apk/debug/app-debug.apk"


def fail(message: str) -> None:
    raise SystemExit(f"OPENING ASSET VERIFICATION FAILED: {message}")


def decode_json(data: bytes, label: str):
    try:
        return json.loads(data.decode("utf-8"))
    except Exception as exc:
        fail(f"{label} is not valid plain UTF-8 JSON: {exc}")


def main() -> None:
    if not CATALOG_GZ.is_file():
        fail(f"downloaded source catalog missing: {CATALOG_GZ}")
    try:
        with gzip.open(CATALOG_GZ, "rt", encoding="utf-8") as stream:
            source_catalog = json.load(stream)
    except Exception as exc:
        fail(f"source catalog GZIP cannot be decoded: {exc}")

    entries = source_catalog.get("entries")
    if not isinstance(entries, list) or not entries:
        fail("source catalog has no entries")

    policy_roots = {
        "B00-836": ("King's Pawn Game", "e2e4"),
        "A09-270": ("Réti Opening", "g1f3 d7d5 c2c4"),
        "A10-279": ("English Opening", "c2c4"),
        "B10-1085": ("Caro-Kann Defense", "e2e4 c7c6"),
        "B20-1195": ("Sicilian Defense", "e2e4 c7c5"),
        "C00-1604": ("French Defense", "e2e4 e7e6"),
        "C60-2619": ("Ruy Lopez", "e2e4 e7e5 g1f3 b8c6 f1b5"),
        "C50-2432": ("Italian Game", "e2e4 e7e5 g1f3 b8c6 f1c4"),
        "C44-2324": ("Scotch Game", "e2e4 e7e5 g1f3 b8c6 d2d4"),
        "E61-3752": ("King's Indian Defense", "d2d4 g8f6 c2c4 g7g6 b1c3"),
    }
    entries_by_id = {str(entry.get("id")): entry for entry in entries if isinstance(entry, dict)}
    for root_id, (expected_family, expected_uci) in policy_roots.items():
        root = entries_by_id.get(root_id)
        if root is None:
            fail(f"Human Mode opening policy root is missing from catalog: {root_id}")
        actual_family = str(root.get("family") or root.get("name") or "")
        if actual_family != expected_family:
            fail(f"opening policy root {root_id} family changed: {actual_family!r} != {expected_family!r}")
        actual_uci = " ".join(str(root.get("uci") or "").split())
        if actual_uci != expected_uci:
            fail(f"opening policy root {root_id} UCI line changed: {actual_uci!r} != {expected_uci!r}")

    # Compatibility example: the catalog must retain this real, legal line.
    # Runtime alternative discovery is generic (family/prefix/transposition); this
    # assertion only protects the named example from silently disappearing.
    compatibility_examples = {
        "B15-1166": (
            "Caro-Kann Defense: Alien Gambit",
            "Caro-Kann Defense",
            "e2e4 c7c6 d2d4 d7d5 b1c3 d5e4 c3e4 g8f6 e4g5 h7h6 g5f7",
        ),
    }
    for entry_id, (expected_name, expected_family, expected_uci) in compatibility_examples.items():
        entry = entries_by_id.get(entry_id)
        if entry is None:
            fail(f"compatibility example is missing from catalog: {entry_id}")
        actual_uci = " ".join(str(entry.get("uci") or "").split())
        if entry.get("name") != expected_name or entry.get("family") != expected_family or actual_uci != expected_uci:
            fail(f"compatibility example {entry_id} changed identity or legal UCI sequence")

    # These prefixes prove that the chosen families contain real responses
    # for the controlled side, rather than merely having a matching label.
    required_policy_lines = {
        "King's Pawn Game": "e2e4 e7e5",
        "Réti Opening": "g1f3 d7d5",
        "English Opening": "c2c4",
        "Caro-Kann Defense": "e2e4 c7c6",
        "Sicilian Defense": "e2e4 c7c5",
        "French Defense": "e2e4 e7e6",
        "Ruy Lopez": "e2e4 e7e5 g1f3 b8c6 f1b5",
        "Italian Game": "e2e4 e7e5 g1f3 b8c6 f1c4",
        "Scotch Game": "e2e4 e7e5 g1f3 b8c6 d2d4",
        "King's Indian Defense": "d2d4 g8f6",
    }
    for family, required_prefix in required_policy_lines.items():
        has_line = any(
            str(entry.get("family") or entry.get("name") or "") == family
            and " ".join(str(entry.get("uci") or "").split()).startswith(required_prefix)
            for entry in entries if isinstance(entry, dict)
        )
        if not has_line:
            fail(f"Human Mode policy family has no required legal catalog continuation: {family} / {required_prefix}")

    expected: dict[str, set[str]] = {}
    for entry in entries:
        if not isinstance(entry, dict) or not entry.get("id") or not entry.get("name"):
            fail("source catalog contains an entry without id/name")
        family = str(entry.get("family") or entry["name"])
        shard = hashlib.sha256(family.encode("utf-8")).hexdigest()[:24]
        expected.setdefault(shard, set()).add(str(entry["id"]))

    if not MANIFEST.is_file():
        fail(f"generated manifest missing: {MANIFEST}")
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    if manifest.get("validLines", 0) <= 0:
        fail("generator manifest reports zero valid opening lines")
    if manifest.get("familyShards") != len(expected):
        fail(f"generator produced {manifest.get('familyShards')} shards, expected {len(expected)}")

    expected_ids = {str(e["id"]) for e in entries}
    generated_ids: set[str] = set()
    expected_position_index: dict[str, list[dict[str, object]]] = {}
    for shard in expected:
        path = VARIATIONS / f"{shard}.json.gz"
        if not path.is_file():
            fail(f"generated shard missing: {path}")
        try:
            with gzip.open(path, "rt", encoding="utf-8") as stream:
                lines = json.load(stream)
        except Exception as exc:
            fail(f"generated shard {path.name} is corrupt: {exc}")
        if not isinstance(lines, list) or not lines:
            fail(f"generated shard {path.name} is empty")
        for line in lines:
            line_id = str(line.get("id", ""))
            positions = line.get("positions")
            if not line_id or not isinstance(positions, list) or not positions:
                fail(f"malformed generated line in {path.name}")
            if any(not isinstance(p.get("fenKey"), str) or not isinstance(p.get("nextMoveUci"), str) for p in positions):
                fail(f"malformed position in {path.name}, line {line_id}")
            generated_ids.add(line_id)
            for ply, position in enumerate(positions):
                expected_position_index.setdefault(position["fenKey"], []).append({
                    "entryId": line_id,
                    "ply": ply,
                    "nextMoveUci": position["nextMoveUci"],
                })
    if expected_ids - generated_ids:
        fail(f"{len(expected_ids - generated_ids)} catalog lines missing generated paths")
    alien_index_hit = any(
        match["entryId"] == "B15-1166" and match["nextMoveUci"] == "g5f7"
        for matches in expected_position_index.values()
        for match in matches
    )
    if not alien_index_hit:
        fail("Caro-Kann Alien Gambit legal White continuation is missing from the generated global position index")
    for matches in expected_position_index.values():
        matches.sort(key=lambda match: (str(match["entryId"]), int(match["ply"])))

    position_index_dir = VARIATIONS / "position_index"
    index_shards = {
        hashlib.sha256(position_key.encode("utf-8")).hexdigest()[:2]
        for position_key in expected_position_index
    }
    if manifest.get("positionIndexShards") != len(index_shards):
        fail(f"position-index shard count {manifest.get('positionIndexShards')} != expected {len(index_shards)}")
    generated_position_index: dict[str, list[dict[str, object]]] = {}
    for shard in sorted(index_shards):
        path = position_index_dir / f"{shard}.json.gz"
        if not path.is_file():
            fail(f"generated position-index shard missing: {path}")
        try:
            with gzip.open(path, "rt", encoding="utf-8") as stream:
                shard_index = json.load(stream)
        except Exception as exc:
            fail(f"generated position-index shard {path.name} is corrupt: {exc}")
        if not isinstance(shard_index, dict) or not shard_index:
            fail(f"generated position-index shard is empty: {path.name}")
        generated_position_index.update(shard_index)
    if generated_position_index != expected_position_index:
        fail("generated global position index does not exactly match the family variation paths")
    if manifest.get("indexedPositions") != len(expected_position_index):
        fail("manifest indexedPositions does not match the generated index")

    # Critical end-to-end check: aapt2 expands .gz assets and strips the suffix.
    if not APK.is_file():
        fail(f"assembled APK missing: {APK}")
    with zipfile.ZipFile(APK) as apk:
        names = set(apk.namelist())
        catalog_path = "assets/openings/opening_catalog.json"
        if catalog_path not in names:
            fail(f"APK missing {catalog_path}; packaged names include: {[n for n in names if 'opening_catalog' in n]}")
        if "assets/openings/opening_catalog.json.gz" in names:
            fail("unexpected .gz catalog path; runtime expects aapt2-expanded .json")
        packaged_catalog = decode_json(apk.read(catalog_path), catalog_path)
        packaged_entries = packaged_catalog.get("entries", [])
        if len(packaged_entries) != len(entries):
            fail(f"APK catalog entry count {len(packaged_entries)} != source count {len(entries)}")

        packaged_position_index: dict[str, list[dict[str, object]]] = {}
        for shard in sorted(index_shards):
            packaged_path = f"assets/opening_variation/position_index/{shard}.json"
            if packaged_path not in names:
                fail(f"APK missing runtime position-index shard {packaged_path}")
            if f"assets/opening_variation/position_index/{shard}.json.gz" in names:
                fail(f"unexpected .gz runtime position-index path for {shard}")
            packaged_position_index.update(decode_json(apk.read(packaged_path), packaged_path))
        if packaged_position_index != expected_position_index:
            fail("packaged APK global position index differs from generated source index")

        packaged_ids: set[str] = set()
        for shard in expected:
            packaged_path = f"assets/opening_variation/{shard}.json"
            if packaged_path not in names:
                fail(f"APK missing runtime shard {packaged_path}")
            if f"assets/opening_variation/{shard}.json.gz" in names:
                fail(f"unexpected .gz runtime shard path for {shard}")
            lines = decode_json(apk.read(packaged_path), packaged_path)
            if not isinstance(lines, list) or not lines:
                fail(f"packaged shard is empty: {packaged_path}")
            for line in lines:
                if not line.get("id") or not isinstance(line.get("positions"), list) or not line["positions"]:
                    fail(f"invalid packaged opening line in {packaged_path}")
                packaged_ids.add(str(line["id"]))

    missing_packaged = expected_ids - packaged_ids
    if missing_packaged:
        fail(f"APK is missing {len(missing_packaged)} generated opening paths")

    print("OPENING ASSET VERIFICATION PASS")
    print(f"Source catalog GZIP: valid, {len(entries)} entries, {len(policy_roots)} policy roots, {len(required_policy_lines)} repertoire continuations, and {len(compatibility_examples)} named compatibility examples verified")
    print(f"Generated GZIP shards: {len(expected)}, {len(generated_ids)} opening paths")
    print(f"Global position index: {len(index_shards)} shards, {len(expected_position_index)} unique positions; Alien Gambit White continuation indexed")
    print(f"Actual APK: catalog, {len(packaged_ids)} opening paths, and all position-index shards present")
    print("Verified Android runtime paths: opening_catalog.json, family shards, and position_index/<sha256-prefix>.json")


if __name__ == "__main__":
    main()
