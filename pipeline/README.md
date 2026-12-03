# WATisEmpty data pipeline

Builds `data/rooms.json`: for each classroom, the scheduled class meetings of a
term, so the app can tell which rooms are free right now.

Rooms come from Quest's *Search for Classes*, read from your own signed-in
browser session for personal use (the UW Open Data API doesn't publish rooms).
The API (key in `pipeline/.env` as `UW_API_KEY`) is used only for terms,
subjects, course numbers, and holiday / important dates.

Nothing scraped is committed: `pipeline/cache/`, `pipeline/.quest-profile/` and
`data/` are gitignored.

## Setup (once)

```
python -m venv pipeline/.venv
pipeline/.venv/Scripts/python -m pip install -r pipeline/requirements.txt
pipeline/.venv/Scripts/python -m playwright install chromium
```

## Run a term

From the repo root (Windows):

```
pipeline\sweep_fall2026.cmd
```

(this builds with `--all-buildings`) or, for any term:

```
pipeline/.venv/Scripts/python pipeline/quest_scrape.py --term 1269 --all
pipeline/.venv/Scripts/python pipeline/build_rooms.py --term 1269
```

1. A Chromium window opens on Quest. **Log in yourself** (WatIAM + Duo). The
   script never sees your password.
2. Press Enter in the terminal. It searches every subject, one at a time,
   with a random 3–5 s pause before each search.
3. It stops immediately on a CAPTCHA, error message, redirect, or session
   timeout. Everything finished so far is cached, so just run it again and it
   resumes where it left off (you may need to log in again).

4. `build_rooms.py` writes `data/rooms.json` and copies it to
   `android/app/src/main/assets/rooms.json` (gitignored). Click **Run** in
   Android Studio to reinstall the app with the new data. Without that file the
   app uses the committed fake `rooms.sample.json` and shows a
   "Sample data — run the scraper" banner.

**How long:** roughly 45–75 minutes for ~250 subjects (about 10–15 s per
search). The terminal shows progress and a live time estimate. Subjects too
big for one Quest search are split into one search per course, which adds time.

**When to run:** once per term before classes start, and again after the
add/drop deadline. To refresh, delete `pipeline/cache/quest/<term>/` first
(cached subjects are never re-searched).

## Options

- `build_rooms.py --buildings MC,DC,PSE` keeps only those buildings
  (default `E5,PSE,MC,DC,RCH,PHY,STC`; PSE is the former E7); `--all-buildings` keeps every room.
  Changing buildings doesn't need a new sweep.
- `build_rooms.py --allow-partial` builds from an unfinished sweep (rooms used
  only by unswept subjects would wrongly look free).
- `quest_scrape.py --subject CS --term 1269` searches one subject and prints
  its table, for checking against Quest.

## Check a room

```
pipeline/.venv/Scripts/python pipeline/check_room.py "MC 4020" "2026-10-05 10:30"
```

Prints what's booked then and when the room is next free. Compare it with Quest.

## rooms.json format

```json
{
  "generatedAt": "2026-12-03T00:25:50Z",
  "termCode": "1269",
  "closedDates": [{"date": "2026-10-12", "name": "Reading Week / Thanksgiving"}],
  "rooms": {
    "RCH 301": [
      {"days": ["Tu", "Th"], "start": "08:30", "end": "09:50",
       "startDate": "2026-09-09", "endDate": "2026-10-20",
       "component": "LEC", "course": "ME 100"}
    ]
  }
}
```

Times are 24h; dates are America/Toronto calendar dates. A meeting happens on
each listed weekday from `startDate` to `endDate` inclusive, except on
`closedDates` (reading week, holidays, university closures). Online, TBA and
blank-room meetings are left out and counted in the build summary.

## If Quest changes

All page selectors are in the `SELECTORS` block at the top of
`quest_scrape.py`. When a form field can't be found, the script prints the
search form's field IDs and labels to make the fix easy.
