#!/usr/bin/env python3
"""Validate the installed glossary's schema and license boundaries."""
import json
import re
import sys
from pathlib import Path

VALID = {"mechanic", "condition", "creature_type", "monster", "plane", "spell", "class", "item", "other", "proper_noun"}
SUBTYPES = {"deity", "character", "place", "faction", "setting"}
NEUTRAL = {"", "a deity name", "a character name", "a place name", "a faction name", "a setting name"}


def validate(path: Path):
    pack = json.loads(path.read_text())
    assert pack["pack_version"] == "1.1.0"
    assert "This work includes material from the System Reference Document 5.2" in pack["license_notice"]
    assert pack["entries"]
    seen = set()
    for entry in pack["entries"]:
        assert entry["term"].strip() and entry["term"].casefold() not in seen, entry
        seen.add(entry["term"].casefold())
        assert entry["category"] in VALID, entry
        assert entry["source"] in {"SRD 5.2", "original"}, entry
        assert len(entry["short_def"]) <= 120, entry
        assert not re.fullmatch(r"[a-z_ ]+ term", entry["short_def"].strip().casefold()), entry
        if entry["short_def"]:
            assert entry.get("def_source") == "original", entry
        if entry["category"] in {"mechanic", "condition", "creature_type", "plane", "class", "item", "other"}:
            assert entry["source"] == "SRD 5.2" and entry["short_def"] and entry.get("def_source") == "original", entry
        if entry["category"] in {"spell", "monster", "proper_noun"}:
            assert not entry["short_def"], entry
        assert isinstance(entry["aliases"], list) and all(isinstance(x, str) and x for x in entry["aliases"]), entry
        subtype = entry.get("subtype")
        assert subtype is None or subtype in SUBTYPES, entry
        if entry["category"] == "proper_noun":
            assert subtype in SUBTYPES and entry["short_def"].strip().casefold() in NEUTRAL, entry
        else:
            assert subtype is None, entry
    assets = path.parents[1]
    forbidden = {".png", ".jpg", ".jpeg", ".webp", ".gif", ".svg"}
    assert not [p for p in assets.rglob("*") if p.is_file() and p.suffix.lower() in forbidden], "unexpected image asset"
    return len(pack["entries"])


if __name__ == "__main__":
    print(f"OK: {validate(Path(sys.argv[1]))} entries; schema, attribution and asset checks passed")
