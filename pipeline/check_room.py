"""Sanity check: what's booked in a room at a given time, and when it's next free.

Usage (from the repo root):
    pipeline/.venv/Scripts/python pipeline/check_room.py "MC 4020" "2026-10-05 10:30"
    pipeline/.venv/Scripts/python pipeline/check_room.py "RCH 301" "2026-11-03 09:00" --file data/rooms.json

Times are 24h America/Toronto local time, matching data/rooms.json.
"""
from __future__ import annotations

import argparse
import difflib
import json
import re
import sys
from datetime import date, datetime
from pathlib import Path

REPO_DIR = Path(__file__).resolve().parent.parent
DAY_CODES = ["Mo", "Tu", "We", "Th", "Fr", "Sa", "Su"]   # date.weekday() order


def normalize_room(s: str) -> str:
    s = re.sub(r"\s+", " ", s.strip().upper())
    return re.sub(r"^([A-Z][A-Z0-9]*?[A-Z])(\d)", r"\1 \2", s) if " " not in s else s


def meetings_on(meetings: list[dict], d: date) -> list[dict]:
    day = DAY_CODES[d.weekday()]
    iso = d.isoformat()
    return [m for m in meetings
            if m["startDate"] <= iso <= m["endDate"] and day in m["days"]]


def describe(m: dict) -> str:
    return f"{m['start']}-{m['end']}  {m['course']} {m['component']}"


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("room", help='e.g. "MC 4020"')
    ap.add_argument("when", help='"YYYY-MM-DD HH:MM" (24h)')
    ap.add_argument("--file", type=Path, default=REPO_DIR / "data" / "rooms.json")
    args = ap.parse_args()

    try:
        when = datetime.strptime(args.when.strip(), "%Y-%m-%d %H:%M")
    except ValueError:
        sys.exit('Time must look like "2026-10-05 10:30"')
    if not args.file.exists():
        sys.exit(f"{args.file} not found. Run pipeline/build_rooms.py first.")
    data = json.loads(args.file.read_text(encoding="utf-8"))
    room = normalize_room(args.room)
    d, t = when.date(), when.strftime("%H:%M")

    print(f"{room} on {d.strftime('%a %Y-%m-%d')} at {t}  "
          f"(data: term {data['termCode']}, generated {data['generatedAt']})")

    if room not in data["rooms"]:
        close = difflib.get_close_matches(room, data["rooms"].keys(), n=5, cutoff=0.6)
        print("No scheduled classes for this room in the data. Either it's free all term, "
              "or its building wasn't included in the build.")
        if close:
            print("Similar rooms:", ", ".join(close))
        return

    all_meetings = data["rooms"][room]
    first = min(m["startDate"] for m in all_meetings)
    last = max(m["endDate"] for m in all_meetings)
    if not first <= d.isoformat() <= last:
        print(f"Outside this room's class dates ({first} to {last}); "
              "no classes scheduled, so it's free.")
        return

    closed = {c["date"]: c["name"] for c in data.get("closedDates", [])}
    if d.isoformat() in closed:
        print(f"No classes today ({closed[d.isoformat()]}), so it's free all day.")
        return

    today = sorted(meetings_on(all_meetings, d), key=lambda m: (m["start"], m["end"]))
    now = [m for m in today if m["start"] <= t < m["end"]]

    if now:
        print("BOOKED now:")
        for m in now:
            print("  ", describe(m), f"   [{m['startDate']} to {m['endDate']}]")
        # Follow back-to-back / overlapping bookings to find when it really frees up.
        free_at = max(m["end"] for m in now)
        changed = True
        while changed:
            changed = False
            for m in today:
                if m["start"] <= free_at < m["end"]:
                    free_at, changed = m["end"], True
        nxt = next((m for m in today if m["start"] >= free_at), None)
        until = f"until {nxt['start']} ({nxt['course']} {nxt['component']})" if nxt \
            else "for the rest of the day"
        print(f"Next free at {free_at}, {until}.")
    else:
        nxt = next((m for m in today if m["start"] > t), None)
        if nxt:
            print(f"FREE now, until {nxt['start']} ({nxt['course']} {nxt['component']}).")
        else:
            print("FREE now, for the rest of the day.")

    if today:
        print("All bookings that day:")
        for m in today:
            print("  ", describe(m))


if __name__ == "__main__":
    main()
