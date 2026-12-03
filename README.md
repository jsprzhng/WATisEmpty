# WATisEmpty

An Android app that shows which University of Waterloo classrooms have **no
scheduled class right now**, and how long they stay that way. A personal-use
project.

- **Map tab:** a campus map with buildings coloured by availability. Gold means
  at least one room has no scheduled class, grey means every room is in use, and
  an outline means there's no classroom data. Tap a building to see its rooms.
- **List tab:** rooms with no scheduled class, longest free first, filterable by
  building and searchable by room name, plus a "Busy now" section.
- **Room detail:** the day's timeline from 8 AM to 10 PM, the room's bookings,
  and the other days of the current week.
- Light, dark, or follow-the-system theme.

Everything is computed on the phone in Waterloo time (America/Toronto) and
updates every minute. The only network use is map tiles.

## How it fits together

```
pipeline/  (Python, run on your computer once per term)
  quest_scrape.py    class meetings + rooms from Quest (your own signed-in session)
  build_rooms.py     -> data/rooms.json, copied to the app's assets
  fetch_buildings.py -> building footprints from OpenStreetMap
        |
        v
android/   (Kotlin + Jetpack Compose)
  app/src/main/assets/rooms.json         real schedule (gitignored, bundled into the APK)
  app/src/main/assets/rooms.sample.json  fake sample (committed, so a fresh clone builds)
  app/src/main/assets/buildings.geojson  campus footprints (OpenStreetMap, committed)
  app/src/main/assets/building_codes.json  Quest building code -> map footprint
```

The UW Open Data API doesn't publish classroom locations, so rooms come from
Quest's *Search for Classes*, read from your own browser session after you log
in yourself. The script never handles your password or Duo. The API (key in
`pipeline/.env`) is used only for terms, subjects, course numbers and
holiday/closure dates.

**Private data never goes into git.** `pipeline/.env`, `pipeline/cache/`,
`pipeline/.quest-profile/`, `data/` and the app's real `rooms.json` are all
gitignored. A fresh clone builds and runs with fake sample data and shows a
"Sample data — run the scraper" banner.

## Each term

1. Run the sweep and build. See [pipeline/README.md](pipeline/README.md) for
   setup and options.
   ```
   pipeline\sweep_fall2026.cmd
   ```
   This logs you into Quest in a browser window, searches every subject (about
   an hour), writes `data/rooms.json` and copies it into the app.
2. Open `android/` in Android Studio and click **Run** to install the updated
   app on your phone.

Run it again after the add/drop deadline. If buildings change (new or renamed
ones), re-run `pipeline/fetch_buildings.py` and check its list of unmatched
codes.

To check a single room from the command line:
```
pipeline\.venv\Scripts\python pipeline\check_room.py "MC 4020" "2026-11-04 10:30"
```

## Building the app

- Requirements: Android Studio (it bundles the JDK and SDK). Min SDK 26.
- `cd android`, then `./gradlew test` for the unit tests and
  `./gradlew assembleDebug` for the APK.
- The free/busy logic (`logic/Availability.kt`) is plain Kotlin with no Android
  imports. It's unit-tested on the JVM, including class boundaries, closed dates,
  weekends and phones set to other time zones.

## Limitations

- **Only regular classes.** Final exams and midterms aren't included, so during
  the exam period the app shows "No classes scheduled today" even though exam
  rooms are in use.
- "No scheduled class" doesn't mean the room is unlocked or unused. Bookings
  that aren't classes (club meetings, events) aren't in Quest's class search.
- Meetings with a TBA room, and online sections, are left out.
- The data is a snapshot from when you ran the scraper. The top bar shows how
  old it is.
- Building codes without an OpenStreetMap footprint (currently EXP and SJ1, plus
  off-campus ARC, DMS, IHB and PHR) appear in the List but not on the map. You
  can fix them by hand in `building_codes.json`.

## Notes

- **Building renames:** E7 is now PSE (Pearl Sullivan Engineering Building), and
  Quest uses PSE.
- **Map data:** © OpenStreetMap contributors, available under the
  [ODbL](https://www.openstreetmap.org/copyright). Tiles come from
  tile.openstreetmap.org via osmdroid, with no API key.
- **License:** MIT (see [LICENSE](LICENSE)).
