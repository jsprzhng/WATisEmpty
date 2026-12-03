"""Download UW main-campus building footprints from OpenStreetMap (one Overpass request).

Writes android/app/src/main/assets/buildings.geojson (public OSM data, committed;
licensed ODbL, (c) OpenStreetMap contributors).

Then fills android/app/src/main/assets/building_codes.json, which maps Quest
building codes (from data/rooms.json) to OSM features. Existing entries in that
file are kept as-is, so hand fixes survive re-runs; only missing codes are
auto-matched. Codes that couldn't be matched are listed at the end.

Usage (from the repo root):
    pipeline/.venv/Scripts/python pipeline/fetch_buildings.py
"""
from __future__ import annotations

import json
import re
import sys
import time
from pathlib import Path

import requests

REPO_DIR = Path(__file__).resolve().parent.parent
ASSETS = REPO_DIR / "android" / "app" / "src" / "main" / "assets"
GEOJSON_OUT = ASSETS / "buildings.geojson"
CODES_OUT = ASSETS / "building_codes.json"
ROOMS = REPO_DIR / "data" / "rooms.json"

OVERPASS_URL = "https://overpass-api.de/api/interpreter"
# South, west, north, east: UW main campus (Ring Road and the buildings just outside it).
CAMPUS_BBOX = (43.4630, -80.5640, 43.4830, -80.5320)

QUERY = f"""
[out:json][timeout:90];
(
  way["building"]({",".join(map(str, CAMPUS_BBOX))});
  relation["building"]({",".join(map(str, CAMPUS_BBOX))});
);
out geom;
"""


RAW_CACHE = REPO_DIR / "pipeline" / "cache" / "overpass_buildings.json"


def fetch(refresh: bool) -> dict:
    """One Overpass request; the raw answer is cached (gitignored) so re-runs are offline."""
    if RAW_CACHE.exists() and not refresh:
        print(f"Using cached Overpass response {RAW_CACHE} (--refresh to download again)")
        return json.loads(RAW_CACHE.read_text(encoding="utf-8"))
    print("Querying Overpass (one request)...")
    for attempt, wait in enumerate((0, 15, 45, 90)):
        if wait:
            print(f"  Overpass busy (HTTP {resp.status_code}); retrying in {wait}s...")
            time.sleep(wait)
        resp = requests.post(OVERPASS_URL, data={"data": QUERY}, timeout=120,
                             headers={"User-Agent": "WATisEmpty-pipeline/1.0 (personal campus map)"})
        if resp.status_code not in (429, 502, 503, 504):
            break
    resp.raise_for_status()
    RAW_CACHE.parent.mkdir(parents=True, exist_ok=True)
    RAW_CACHE.write_text(resp.text, encoding="utf-8")
    return resp.json()


def _stitch(segments: list[list[tuple[float, float]]]) -> list[list[tuple[float, float]]]:
    """Join open way segments of a multipolygon into closed rings."""
    rings, segs = [], [s[:] for s in segments if len(s) > 1]
    while segs:
        ring = segs.pop(0)
        changed = True
        while ring[0] != ring[-1] and changed:
            changed = False
            for i, s in enumerate(segs):
                if s[0] == ring[-1]:
                    ring += s[1:]
                elif s[-1] == ring[-1]:
                    ring += s[::-1][1:]
                elif s[-1] == ring[0]:
                    ring = s[:-1] + ring
                elif s[0] == ring[0]:
                    ring = s[::-1][:-1] + ring
                else:
                    continue
                segs.pop(i); changed = True
                break
        if ring[0] == ring[-1] and len(ring) >= 4:
            rings.append(ring)
    return rings


def to_geojson(osm: dict) -> dict:
    features = []
    for el in osm["elements"]:
        tags = el.get("tags", {})
        if el["type"] == "way":
            ring = [(p["lon"], p["lat"]) for p in el.get("geometry", [])]
            if len(ring) < 4 or ring[0] != ring[-1]:
                continue
            polygons = [[ring]]
        else:  # multipolygon relation
            outer = [[(p["lon"], p["lat"]) for p in m.get("geometry", [])]
                     for m in el.get("members", []) if m.get("role") == "outer"]
            inner = [[(p["lon"], p["lat"]) for p in m.get("geometry", [])]
                     for m in el.get("members", []) if m.get("role") == "inner"]
            outers, inners = _stitch(outer), _stitch(inner)
            if not outers:
                continue
            # Inner rings are attached to the first outer ring (fine for campus buildings).
            polygons = [[outers[0], *inners]] + [[o] for o in outers[1:]]
        keep = {k: tags[k] for k in ("name", "ref", "short_name", "alt_name", "official_name",
                                     "loc_ref", "building", "operator") if k in tags}
        features.append({
            "type": "Feature",
            "id": f"{el['type']}/{el['id']}",
            "properties": {"osm_id": f"{el['type']}/{el['id']}", **keep},
            "geometry": {"type": "MultiPolygon",
                         "coordinates": [[[list(map(lambda c: round(c, 7), pt)) for pt in ring]
                                          for ring in poly] for poly in polygons]},
        })
    return {
        "type": "FeatureCollection",
        "attribution": "© OpenStreetMap contributors (ODbL)",
        "features": sorted(features, key=lambda f: f["id"]),
    }


def candidate_codes(props: dict) -> set[str]:
    """Building codes an OSM feature advertises in its ref / short_name / name tags."""
    out = set()
    for key in ("ref", "short_name", "loc_ref", "alt_name"):
        for part in re.split(r"[;,/]", props.get(key, "")):
            part = part.strip().upper()
            if re.fullmatch(r"[A-Z][A-Z0-9]{0,5}", part):
                out.add(part)
    # e.g. "Mathematics & Computer Building (MC)"
    for m in re.finditer(r"\(([A-Z][A-Z0-9]{0,5})\)", props.get("name", "")):
        out.add(m.group(1))
    return out


# Codes whose OSM footprint has no ref tag, matched by exact OSM name instead.
NAME_HINTS = {
    "M3": "Mathematics 3",
    "RAC": "Research Advancement Centre",
}
CAMPUS_BUILDING_TYPES = {"university", "college", "school", "dormitory"}


def is_campus_feature(props: dict) -> bool:
    """Drop the unnamed houses etc. that fall inside the campus box."""
    return bool(props.get("name") or props.get("ref")) or props.get("building") in CAMPUS_BUILDING_TYPES


def main():
    gj = to_geojson(fetch(refresh="--refresh" in sys.argv))

    if not ROOMS.exists():
        sys.exit(f"{ROOMS} not found; run build_rooms.py first to know which codes to match.")
    codes = sorted({room.split()[0] for room in json.loads(ROOMS.read_text(encoding="utf-8"))["rooms"]})

    existing = json.loads(CODES_OUT.read_text(encoding="utf-8")) if CODES_OUT.exists() else {}
    mapping = existing.get("codes", {})
    hand_mapped = {i for v in mapping.values() for i in v["osm"]}

    total = len(gj["features"])
    gj["features"] = [f for f in gj["features"]
                      if is_campus_feature(f["properties"]) or f["id"] in hand_mapped]
    ASSETS.mkdir(parents=True, exist_ok=True)
    GEOJSON_OUT.write_text(json.dumps(gj, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    print(f"Wrote {len(gj['features'])} campus building footprints (of {total} in the box) to {GEOJSON_OUT}")

    by_code: dict[str, list[dict]] = {}
    for f in gj["features"]:
        for c in candidate_codes(f["properties"]):
            by_code.setdefault(c, []).append(f)
    for code in codes:
        if code in by_code:
            continue
        # The code as a word in the name ("St. Jerome's Academic Centre SJ2"), or a known exact name.
        hint = NAME_HINTS.get(code)
        hits = [f for f in gj["features"]
                if re.search(rf"(?<![A-Za-z0-9]){re.escape(code)}(?![A-Za-z0-9])", f["properties"].get("name", ""))
                or (hint is not None and f["properties"].get("name") == hint)]
        if hits:
            by_code[code] = hits

    added = []
    for code in codes:
        if code in mapping:
            continue
        feats = by_code.get(code, [])
        if feats:
            mapping[code] = {"osm": [f["id"] for f in feats],
                             "name": feats[0]["properties"].get("name", "")}
            added.append(code)

    ids = {f["id"] for f in gj["features"]}
    stale = sorted(c for c, v in mapping.items() if not set(v["osm"]) <= ids)
    unmatched = sorted(c for c in codes if c not in mapping)

    CODES_OUT.write_text(json.dumps({
        "_comment": "Quest building code -> OSM feature ids in buildings.geojson. "
                    "Edit by hand; fetch_buildings.py only adds missing codes.",
        "codes": dict(sorted(mapping.items())),
    }, indent=1, ensure_ascii=False), encoding="utf-8")

    print(f"{len(codes)} building codes in rooms.json; {len(mapping)} mapped "
          f"({len(added)} newly auto-matched), {len(unmatched)} unmatched.")
    for c in added:
        print(f"  + {c:6} -> {', '.join(mapping[c]['osm'])}  {mapping[c]['name']}")
    if stale:
        print("WARNING: these mappings point at OSM ids no longer in buildings.geojson:", ", ".join(stale))
    if unmatched:
        print("UNMATCHED (add by hand to building_codes.json):", ", ".join(unmatched))


if __name__ == "__main__":
    main()
