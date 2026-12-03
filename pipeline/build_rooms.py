"""Build data/rooms.json from the cached Quest sweep.

Usage (from the repo root):
    pipeline/.venv/Scripts/python pipeline/build_rooms.py                  # current term, default buildings
    pipeline/.venv/Scripts/python pipeline/build_rooms.py --term 1269 --buildings MC,DC
    pipeline/.venv/Scripts/python pipeline/build_rooms.py --all-buildings

Output (24h times; dates are America/Toronto calendar dates, as Quest shows them):
    { generatedAt, termCode, closedDates: [{date, name}],
      rooms: { "MC 4020": [ {days, start, end, startDate, endDate, component, course} ] } }
"""
from __future__ import annotations

import argparse
import json
import re
import shutil
import sys
from collections import Counter, defaultdict
from datetime import date, datetime, timedelta, timezone
from pathlib import Path

from quest_scrape import QUEST_CACHE, is_tba_room, rows_from_raw
from uwapi import UWApi

REPO_DIR = Path(__file__).resolve().parent.parent
DEFAULT_OUT = REPO_DIR / "data" / "rooms.json"
# Bundled into the APK; gitignored. Rebuild/Run in Android Studio to update the phone.
APP_ASSET = REPO_DIR / "android" / "app" / "src" / "main" / "assets" / "rooms.json"
DEFAULT_BUILDINGS = ["E5", "PSE", "MC", "DC", "RCH", "PHY", "STC"]  # PSE = former E7

# Important-date names (or types) that mean "no classes that day".
CLOSED_DATE_NAMES = ("reading week", "pre-examination study days")
CLOSED_DATE_TYPES = ("university closure",)

ROOM_RE = re.compile(r"^([A-Z][A-Z0-9]{0,5})\s+([A-Z0-9][A-Z0-9.\-]*)$")


def is_online(room: str) -> bool:
    r = room.upper()
    return r.startswith(("ONLN", "ONLINE")) or "ONLINE" in r


def normalize_room(room: str) -> str:
    return re.sub(r"\s+", " ", room.replace("\xa0", " ")).strip().upper()


def closed_dates(api: UWApi, term: dict) -> list[dict]:
    begin = date.fromisoformat(term["termBeginDate"][:10])
    end = date.fromisoformat(term["termEndDate"][:10])
    names: dict[date, set[str]] = defaultdict(set)

    def add_range(start: date, stop: date, name: str):
        d = start
        while d <= stop:
            if begin <= d <= end:
                names[d].add(name)
            d += timedelta(days=1)

    for item in api.get("ImportantDates"):
        name = item.get("name") or ""
        kind = (item.get("importantDateType") or "").lower()
        if name.lower() not in CLOSED_DATE_NAMES and kind not in CLOSED_DATE_TYPES:
            continue
        for d in item.get("details") or []:
            if d.get("termName") != term["name"] or not d.get("startDate"):
                continue
            s = date.fromisoformat(d["startDate"][:10])
            e = date.fromisoformat(d["endDate"][:10]) if d.get("endDate") else s
            add_range(s, e, name)

    for year in sorted({begin.year, end.year}):
        for h in api.get(f"HolidayDates/paidholidays/{year}"):
            d = date.fromisoformat(h["holidayDate"][:10])
            add_range(d, d, h["name"])

    return [{"date": d.isoformat(), "name": " / ".join(sorted(n))}
            for d, n in sorted(names.items())]


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--term", help="term code (default: /v3/Terms/current)")
    g = ap.add_mutually_exclusive_group()
    g.add_argument("--buildings", default=",".join(DEFAULT_BUILDINGS),
                   help=f"comma-separated building codes to keep (default {','.join(DEFAULT_BUILDINGS)})")
    g.add_argument("--all-buildings", action="store_true", help="keep rooms in every building")
    ap.add_argument("--out", type=Path, default=DEFAULT_OUT,
                    help="output file; only the default data/rooms.json is copied into the app")
    ap.add_argument("--no-app-copy", action="store_true",
                    help=f"don't copy the result to {APP_ASSET.relative_to(REPO_DIR)}")
    ap.add_argument("--allow-partial", action="store_true",
                    help="build even if some subjects haven't been swept yet "
                         "(rooms used only by missing subjects would look free)")
    args = ap.parse_args()

    api = UWApi()
    term_code = args.term or api.get("Terms/current")["termCode"]
    term = api.get(f"Terms/{term_code}")
    buildings = None if args.all_buildings else {
        b.strip().upper() for b in args.buildings.split(",") if b.strip()}

    cache_dir = QUEST_CACHE / term_code
    files = sorted(cache_dir.glob("*.json")) if cache_dir.exists() else []
    files = [f for f in files if not f.name.startswith("_")]
    have = {f.stem for f in files}
    expected = {s["code"].strip().upper() for s in api.get("Subjects")}
    missing = sorted(expected - have)
    if missing and not args.allow_partial:
        sys.exit(f"{len(missing)} of {len(expected)} subjects not swept yet for {term_code} "
                 f"(e.g. {', '.join(missing[:8])}).\nRun the sweep first: "
                 f"pipeline/.venv/Scripts/python pipeline/quest_scrape.py --term {term_code} --all\n"
                 "or pass --allow-partial to build anyway.")

    skipped = Counter()
    statuses = Counter()
    rooms: dict[str, set[tuple]] = defaultdict(set)
    warnings: list[str] = []
    total_meetings = 0

    for f in files:
        doc = json.loads(f.read_text(encoding="utf-8"))
        statuses["not offered in Quest" if doc.get("status") == "not offered in Quest"
                 else "split" if str(doc.get("status", "")).startswith("split") else "ok"] += 1
        rows, warns = rows_from_raw(doc["sections"])
        warnings += warns
        for r in rows:
            total_meetings += 1
            room = normalize_room(r["room"] or "")
            if is_tba_room(room):
                skipped["TBA/blank room"] += 1; continue
            if is_online(room):
                skipped["online"] += 1; continue
            m = ROOM_RE.match(room)
            if not m:
                skipped["room not in 'BLDG ROOM' form"] += 1
                warnings.append(f"{r['course']} {r['section']}: unusual room {room!r}")
                continue
            if not r["days"] or not r["start"] or not r["end"]:
                skipped["TBA/missing day or time"] += 1; continue
            if not r["startDate"] or not r["endDate"]:
                skipped["missing dates"] += 1; continue
            if buildings is not None and m.group(1) not in buildings:
                skipped["building not selected"] += 1; continue
            rooms[room].add((tuple(r["days"]), r["start"], r["end"], r["startDate"],
                             r["endDate"], r["component"], r["course"]))

    out_rooms = {}
    for room in sorted(rooms):
        out_rooms[room] = [
            {"days": list(d), "start": s, "end": e, "startDate": sd, "endDate": ed,
             "component": comp, "course": course}
            # Full-key sort so identical input always gives identical output.
            for (d, s, e, sd, ed, comp, course) in sorted(
                rooms[room], key=lambda t: (t[3], t[1], t[2], t[6], t[5] or "", t[0], t[4]))]

    doc = {
        "generatedAt": datetime.now(timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z"),
        "termCode": term_code,
        "closedDates": closed_dates(api, term),
        "rooms": out_rooms,
    }
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(doc, indent=1), encoding="utf-8")
    copied = False
    if args.out.resolve() == DEFAULT_OUT.resolve() and not args.no_app_copy:
        APP_ASSET.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(args.out, APP_ASSET)
        copied = True

    kept = sum(len(v) for v in out_rooms.values())
    seen_buildings = Counter(r.split()[0] for r in out_rooms)
    print(f"Wrote {args.out}")
    if copied:
        print(f"Copied to {APP_ASSET} - click Run in Android Studio to put it on your phone.")
    print(f"Term {term_code} ({term['name']}): {len(files)} subject files "
          f"({', '.join(f'{n} {k}' for k, n in statuses.items())})"
          + (f", {len(missing)} subjects MISSING" if missing else ""))
    print(f"Buildings: {'all' if buildings is None else ', '.join(sorted(buildings))}")
    print(f"Rooms: {len(out_rooms)}  ({', '.join(f'{b} {n}' for b, n in sorted(seen_buildings.items()))})")
    print(f"Meetings kept: {kept} (unique) of {total_meetings} meeting rows read")
    print("Skipped:")
    for reason, n in skipped.most_common():
        print(f"  {n:6d}  {reason}")
    dupes = total_meetings - sum(skipped.values()) - kept
    if dupes:
        print(f"  {dupes:6d}  duplicates (cross-listed courses / repeated rows)")
    print(f"Closed dates: {len(doc['closedDates'])}")
    if buildings:
        absent = sorted(buildings - set(seen_buildings))
        if absent:
            print(f"WARNING: no rooms found in {', '.join(absent)} (typo, or no classes there?)")
    if warnings:
        print(f"{len(warnings)} parse warning(s), first 10:")
        for w in warnings[:10]:
            print("  -", w)


if __name__ == "__main__":
    main()
