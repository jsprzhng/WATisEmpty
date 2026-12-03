"""Scrape class meetings (with rooms) from Quest "Search for Classes".

Personal use only. You log in yourself in the visible browser window; this
script never sees, stores, or types your password and never touches Duo.
One search at a time, 3-5 s random pause before each search.

Collected per meeting (nothing else): course code, section, component,
days, start/end time, start/end date, room. Instructor columns are never read.

Usage (from the repo root):
    pipeline/.venv/Scripts/python pipeline/quest_scrape.py                 # ME, current term
    pipeline/.venv/Scripts/python pipeline/quest_scrape.py --term 1271 --subject CS
    pipeline/.venv/Scripts/python pipeline/quest_scrape.py --term 1269 --all   # full sweep

Results are cached in pipeline/cache/quest/<term>/<SUBJECT>.json. A cached
subject is never scraped again; delete its file yourself to re-scrape it.
"""
from __future__ import annotations

import argparse
import json
import random
import re
import sys
import time
from contextlib import contextmanager
from datetime import date, datetime, timezone
from pathlib import Path
from urllib.parse import urlparse

from playwright.sync_api import Error as PWError, Frame, Page, sync_playwright

from uwapi import UWApi

PIPELINE_DIR = Path(__file__).resolve().parent
PROFILE_DIR = PIPELINE_DIR / ".quest-profile"
QUEST_CACHE = PIPELINE_DIR / "cache" / "quest"

# ---------------------------------------------------------------------------
# Everything that depends on Quest's page structure lives here.
# If Quest changes, this is the block to fix.
# ---------------------------------------------------------------------------
QUEST_HOST = "quest.pecs.uwaterloo.ca"
QUEST_START_URL = f"https://{QUEST_HOST}/psp/SS/?cmd=login"
CLASS_SEARCH_URL = (f"https://{QUEST_HOST}/psc/SS/ACADEMIC/SA/c/"
                    "SA_LEARNER_SERVICES.CLASS_SEARCH.GBL")

SELECTORS = {
    # Search form
    "term_select":     '[id="CLASS_SRCH_WRK2_STRM$35$"]',
    # Subject may be a dropdown (..._SUBJECT_SRCH$n) or a text box (..._SUBJECT$n)
    "subject_field":   'select[id^="SSR_CLSRCH_WRK_SUBJECT"], '
                       'input[type="text"][id^="SSR_CLSRCH_WRK_SUBJECT"]',
    "open_only_box":   'input[type="checkbox"][id^="SSR_CLSRCH_WRK_SSR_OPEN_ONLY"]',
    # Course Number criterion (Quest needs a 2nd criterion besides subject):
    # operator dropdown set to "greater than or equal to", number box set to 1.
    "catalog_op":      'select[id^="SSR_CLSRCH_WRK_SSR_EXACT_MATCH1"]',
    "catalog_nbr":     'input[type="text"][id^="SSR_CLSRCH_WRK_CATALOG_NBR"]',
    "search_button":   '[id="CLASS_SRCH_WRK2_SSR_PB_CLASS_SRCH"]',
    # PeopleSoft "processing" spinner shown during postbacks
    "busy":            '[id="WAIT_win0"], [id="processing"]',
    # ">50 classes, continue?" confirmation
    "big_result_ok":   '[id="#ICSave"]',
    # Results
    "course_header":   '[id^="win0divSSR_CLSRSLT_WRK_GROUPBOX2GP$"]',
    "section_name":    '[id^="MTG_CLASSNAME$"]',
    "results_marker":  '[id^="win0divSSR_CLSRSLT_WRK_GROUPBOX2GP$"]',
    # Per-section meeting cells; "$N" is the section's index from MTG_CLASSNAME$N.
    # Instructor (MTG_INSTR$N) is deliberately absent.
    "meeting_daytime": 'MTG_DAYTIME${n}',
    "meeting_room":    'MTG_ROOM${n}',
    # UW's Quest puts meeting dates in the MTG_TOPIC column (confirmed 2026-12-02);
    # if it's empty, the extractor searches the row for a date-range cell.
    "meeting_dates":   'MTG_TOPIC${n}',
    # Messages PeopleSoft shows in-page
    "error_text":      '[id="DERIVED_CLSMSG_ERROR_TEXT"], [id="win0divDERIVED_CLSMSG_ERROR_TEXT"]',
    "alert_text":      '[id="alertmsg"], [id="ALERTMSG"], .PSERRORMSG, .ps_alert-message',
}
NO_RESULTS_PATTERNS = ("no results", "no classes found", "returns no results")
TIMEOUT_PATTERNS = ("session has timed out", "you have been signed out",
                    "signed off", "your session has expired", "sign in to your account")
CAPTCHA_PATTERNS = ("captcha", "are you a robot", "unusual traffic")
# ---------------------------------------------------------------------------

STEP_TIMEOUT_S = 60


class StopScrape(Exception):
    """Something unexpected happened; stop immediately and tell the user."""


# ------------------------------- parsing ----------------------------------

DAY_TOKENS = ["Mo", "Tu", "We", "Th", "Fr", "Sa", "Su"]
# UW-style single letters, used only if the two-letter form doesn't fit.
SHORT_DAYS = [("Th", "Th"), ("Su", "Su"), ("M", "Mo"), ("T", "Tu"), ("W", "We"),
              ("F", "Fr"), ("S", "Sa"), ("U", "Su"), ("R", "Th")]


def parse_days(s: str) -> list[str] | None:
    s = s.strip()
    if not s:
        return None
    out, i = [], 0
    while i < len(s) and s[i:i + 2] in DAY_TOKENS:
        out.append(s[i:i + 2]); i += 2
    if i == len(s):
        return out
    out, i = [], 0
    while i < len(s):
        for tok, day in SHORT_DAYS:
            if s.startswith(tok, i):
                out.append(day); i += len(tok); break
        else:
            return None
    return out


def to_24h(t: str) -> str | None:
    t = t.strip().upper().replace(" ", "")
    for fmt in ("%I:%M%p", "%H:%M"):
        try:
            return datetime.strptime(t, fmt).strftime("%H:%M")
        except ValueError:
            pass
    return None


DAYTIME_RE = re.compile(r"^\s*([A-Za-z]+)\s+(\d{1,2}:\d{2}\s*[APap]?[Mm]?)\s*-\s*"
                        r"(\d{1,2}:\d{2}\s*[APap]?[Mm]?)\s*$")


def parse_daytime(s: str) -> dict:
    """'TuTh 10:00AM - 11:20AM' -> {days, start, end}; TBA/blank -> Nones."""
    m = DAYTIME_RE.match(s)
    if not m:
        return {"days": None, "start": None, "end": None}
    return {"days": parse_days(m.group(1)), "start": to_24h(m.group(2)),
            "end": to_24h(m.group(3))}


def _parse_date(s: str) -> date | None:
    s = s.strip()
    for fmt in ("%Y-%m-%d", "%Y/%m/%d", "%m/%d/%Y", "%d/%m/%Y", "%b %d, %Y", "%d-%b-%Y"):
        try:
            return datetime.strptime(s, fmt).date()
        except ValueError:
            pass
    return None


def parse_dates(s: str) -> dict:
    """'01/11/2027 - 04/12/2027' -> ISO start/end. Unparseable -> Nones."""
    parts = [p for p in re.split(r"\s+-\s+", s.strip()) if p]
    if len(parts) != 2:
        return {"startDate": None, "endDate": None}
    a, b = _parse_date(parts[0]), _parse_date(parts[1])
    return {"startDate": a.isoformat() if a else None,
            "endDate": b.isoformat() if b else None}


SECTION_RE = re.compile(r"(\d{3})\s*-\s*([A-Z]{3})|([A-Z]{3})\s+(\d{3})")
COURSE_RE = re.compile(r"^\s*([A-Z]{2,8})\s+(\d{1,4}[A-Z]{0,2})\b")   # e.g. "ME 100", "PD 1"


def parse_section(s: str) -> tuple[str | None, str | None]:
    m = SECTION_RE.search(s)
    if not m:
        return None, None
    return (m.group(1), m.group(2)) if m.group(1) else (m.group(4), m.group(3))


def parse_course(header: str) -> str | None:
    m = COURSE_RE.match(header.replace("\xa0", " "))
    return f"{m.group(1)} {m.group(2)}" if m else None


def split_cell(text: str) -> list[str]:
    return [ln.strip() for ln in text.replace("\xa0", " ").splitlines() if ln.strip()]


def is_tba_room(room: str | None) -> bool:
    return not room or room.strip().upper() == "TBA"


def rows_from_raw(raw_sections: list[dict]) -> tuple[list[dict], list[str]]:
    """Turn raw cell text into meeting rows. Returns (rows, warnings)."""
    rows, warnings = [], []
    for sec in raw_sections:
        course = parse_course(sec["courseHeader"])
        section, component = parse_section(sec["sectionText"])
        daytimes = split_cell(sec["daytime"])
        rooms = split_cell(sec["room"])
        dates = split_cell(sec["dates"])
        n = max(len(daytimes), len(rooms), len(dates), 1)
        if not (len(daytimes) == len(rooms) == len(dates)) and not all(map(is_tba_room, rooms)):
            warnings.append(f"{course} {component} {section}: cell line counts differ "
                            f"(daytime={len(daytimes)}, room={len(rooms)}, dates={len(dates)})")
        if course is None or section is None:
            warnings.append(f"could not parse course/section from "
                            f"{sec['courseHeader'][:40]!r} / {sec['sectionText'][:40]!r}")
        for i in range(n):
            dt = daytimes[i] if i < len(daytimes) else ""
            rm = rooms[i] if i < len(rooms) else ""
            ds = dates[i] if i < len(dates) else ""
            row = {"course": course, "section": section, "component": component,
                   **parse_daytime(dt), "room": rm or None, **parse_dates(ds),
                   "raw": {"daytime": dt, "room": rm, "dates": ds}}
            if dt and dt.upper() != "TBA" and row["start"] is None:
                warnings.append(f"{course} {section}: unparsed day/time {dt!r}")
            if ds and ds.upper() != "TBA" and row["startDate"] is None:
                warnings.append(f"{course} {section}: unparsed dates {ds!r}")
            rows.append(row)
    return rows, warnings


# ------------------------------ browser side -------------------------------

def pause_between_searches():
    time.sleep(random.uniform(3.0, 5.0))


def wait_enter(msg: str):
    input(f"\n>>> {msg}\n    Press Enter to continue (Ctrl+C to quit)... ")


def find_frame(page: Page, selector: str) -> Frame | None:
    for fr in page.frames:
        try:
            if fr.query_selector(selector):
                return fr
        except PWError:
            continue
    return None


def frame_text(fr: Frame) -> str:
    try:
        return fr.inner_text("body", timeout=5000).lower()
    except PWError:
        return ""


def check_guards(page: Page, dialogs: list[str]):
    """Stop on redirect away from Quest, timeout, CAPTCHA, or native dialog."""
    if dialogs:
        raise StopScrape(f"Browser dialog appeared: {dialogs[-1]!r}")
    host = urlparse(page.url).hostname or ""
    if host != QUEST_HOST:
        raise StopScrape(f"Redirected away from Quest to {host or page.url!r} "
                         "(session timeout or login page?)")
    # Quest keeps "cmd=login" in the URL even after a successful sign-in, so
    # only logout/expire in the URL count; a real login page is detected by
    # its password field below.
    if re.search(r"cmd=(logout|expire)", page.url, re.I):
        raise StopScrape(f"Quest sent us to a signed-out/expired page: {page.url}")
    for fr in page.frames:
        try:
            pw_field = fr.query_selector('input[type="password"]')
        except PWError:
            pw_field = None
        if pw_field and pw_field.is_visible():
            raise StopScrape("A login form is showing (not logged in, or session timed out)")
        src = (fr.url or "").lower()
        if any(k in src for k in ("recaptcha", "hcaptcha", "turnstile", "captcha")):
            raise StopScrape("CAPTCHA frame detected")
        txt = frame_text(fr)
        if any(p in txt for p in CAPTCHA_PATTERNS):
            raise StopScrape("Page mentions a CAPTCHA / robot check")
        if any(p in txt for p in TIMEOUT_PATTERNS):
            raise StopScrape("Page says the session timed out / signed out")


def wait_not_busy(fr: Frame, page: Page, dialogs: list[str]):
    deadline = time.monotonic() + STEP_TIMEOUT_S
    time.sleep(0.5)
    while time.monotonic() < deadline:
        check_guards(page, dialogs)
        busy = [el for el in fr.query_selector_all(SELECTORS["busy"]) if el.is_visible()]
        if not busy:
            return
        time.sleep(0.5)
    raise StopScrape("Quest stayed busy for over a minute")


def page_message(fr: Frame) -> str:
    for key in ("error_text", "alert_text"):
        for el in fr.query_selector_all(SELECTORS[key]):
            try:
                if el.is_visible() and el.inner_text().strip():
                    return el.inner_text().strip()
            except PWError:
                pass
    return ""


def open_class_search(page: Page, dialogs: list[str]) -> Frame:
    page.goto(CLASS_SEARCH_URL, wait_until="domcontentloaded")
    check_guards(page, dialogs)
    for _ in range(2):
        deadline = time.monotonic() + 20
        while time.monotonic() < deadline:
            fr = find_frame(page, SELECTORS["term_select"])
            if fr:
                return fr
            time.sleep(1)
        wait_enter("Couldn't find the class search form. In the browser, open "
                   "'Search for Classes' yourself so the Term/Subject fields are visible.")
        check_guards(page, dialogs)
    raise StopScrape(f"Class search form not found (selector {SELECTORS['term_select']})")


def select_value(fr: Frame, page: Page, dialogs, key: str, value: str):
    el = fr.query_selector(SELECTORS[key])
    if not el:
        raise StopScrape(f"Missing form field {key}: {SELECTORS[key]}")
    options = fr.eval_on_selector_all(f'{SELECTORS[key]} option', "os => os.map(o => o.value)")
    if value not in options:
        raise StopScrape(f"{value!r} is not an option in {key} (options include {options[:8]})")
    if el.input_value() != value:
        fr.select_option(SELECTORS[key], value=value)
        wait_not_busy(fr, page, dialogs)


FIELD_INVENTORY_JS = """
() => {
  const label = el => {
    const l = el.id && document.querySelector(`label[for="${CSS.escape(el.id)}"]`);
    return (l ? l.innerText : (el.getAttribute("aria-label") || el.title || "")).trim().slice(0, 40);
  };
  const out = [];
  for (const el of document.querySelectorAll("select, input, button, textarea")) {
    if (!el.id || el.type === "hidden") continue;
    let extra = "";
    if (el.tagName === "SELECT")
      extra = Array.from(el.options).slice(0, 4).map(o => o.value + "=" + o.text.trim().slice(0, 15)).join(" | ");
    out.push(`${el.tagName.toLowerCase()}${el.type ? "[" + el.type + "]" : ""}  id=${el.id}  label=${JSON.stringify(label(el))}  ${extra}`);
  }
  return out.slice(0, 80);
}
"""


def stop_with_field_inventory(fr: Frame, msg: str):
    """Print the search form's own field IDs/labels (no personal data) and stop."""
    try:
        fields = fr.evaluate(FIELD_INVENTORY_JS)
    except PWError as e:
        fields = [f"(could not list fields: {e})"]
    print("\nForm fields on the class search page (send this to fix the selectors):")
    for f in fields:
        print("   ", f)
    raise StopScrape(msg)


class NotOffered(Exception):
    """Quest doesn't list this subject for the term."""


class TooMany(Exception):
    """Quest refused the search because it would return too many classes."""


# Filled in on the first search when the subject field is a dropdown, so a
# sweep can also cover subjects Quest lists but the API doesn't.
quest_subject_options: list[str] = []


def set_subject(fr: Frame, page: Page, dialogs, subject: str):
    el = fr.query_selector(SELECTORS["subject_field"])
    if not el:
        stop_with_field_inventory(fr, f"Subject field not found: {SELECTORS['subject_field']}")
    sel = f'[id="{el.get_attribute("id")}"]'
    if el.evaluate("e => e.tagName") == "SELECT":
        options = fr.eval_on_selector_all(f"{sel} option", "os => os.map(o => o.value)")
        quest_subject_options[:] = [o for o in options if o.strip()]
        if subject not in options:
            raise NotOffered(subject)
        if el.input_value() != subject:
            fr.select_option(sel, value=subject)
            wait_not_busy(fr, page, dialogs)
    else:
        fr.fill(sel, subject)
        fr.press(sel, "Tab")          # PeopleSoft validates on blur
        wait_not_busy(fr, page, dialogs)
        msg = page_message(fr).lower()
        if "invalid" in msg or "not valid" in msg:
            raise NotOffered(subject)
        if fr.input_value(sel).strip().upper() != subject:
            raise StopScrape(f"Subject box shows {fr.input_value(sel)!r} after typing {subject!r}")


# Course Number criterion. Quest needs a 2nd criterion besides subject.
ALL_COURSES = ("greater than or equal to", "1")
TOO_MANY_PATTERNS = ("maximum", "exceed", "too many")


def set_course_number(fr: Frame, page: Page, dialogs, op_text: str, number: str):
    op = fr.query_selector(SELECTORS["catalog_op"])
    if not op:
        stop_with_field_inventory(fr, f"Course number operator not found: {SELECTORS['catalog_op']}")
    op_sel = f'[id="{op.get_attribute("id")}"]'
    value = fr.eval_on_selector_all(
        f"{op_sel} option",
        "(os, t) => { const o = os.find(o => o.text.trim().toLowerCase() === t); "
        "return o ? o.value : null; }", op_text)
    if value is None:
        texts = fr.eval_on_selector_all(f"{op_sel} option", "os => os.map(o => o.text.trim())")
        raise StopScrape(f"No {op_text!r} option in course number operator (has {texts})")
    if op.input_value() != value:
        fr.select_option(op_sel, value=value)
        wait_not_busy(fr, page, dialogs)

    box = fr.query_selector(SELECTORS["catalog_nbr"])
    if not box:
        stop_with_field_inventory(fr, f"Course number box not found: {SELECTORS['catalog_nbr']}")
    box_sel = f'[id="{box.get_attribute("id")}"]'
    fr.fill(box_sel, number)
    fr.press(box_sel, "Tab")
    wait_not_busy(fr, page, dialogs)
    if fr.input_value(box_sel).strip() != number:
        raise StopScrape(f"Course number box shows {fr.input_value(box_sel)!r} after typing {number!r}")


def run_search(page: Page, dialogs: list[str], term: str, subject: str,
               catalog: tuple[str, str] = ALL_COURSES) -> list[dict]:
    fr = open_class_search(page, dialogs)
    select_value(fr, page, dialogs, "term_select", term)
    fr = find_frame(page, SELECTORS["subject_field"]) or find_frame(
        page, SELECTORS["term_select"]) or fr
    set_subject(fr, page, dialogs, subject)
    set_course_number(fr, page, dialogs, *catalog)

    box = fr.query_selector(SELECTORS["open_only_box"])
    if not box:
        stop_with_field_inventory(
            fr, f"'Open classes only' checkbox not found: {SELECTORS['open_only_box']}")
    if box.is_checked():
        box.uncheck()
        wait_not_busy(fr, page, dialogs)
    if fr.query_selector(SELECTORS["open_only_box"]).is_checked():
        raise StopScrape("'Open classes only' is still checked after unchecking it")

    if not fr.query_selector(SELECTORS["search_button"]):
        stop_with_field_inventory(fr, f"Search button not found: {SELECTORS['search_button']}")
    pause_between_searches()
    fr.click(SELECTORS["search_button"])

    deadline = time.monotonic() + STEP_TIMEOUT_S
    confirmed_big = False
    while time.monotonic() < deadline:
        time.sleep(1)
        check_guards(page, dialogs)
        fr = find_frame(page, SELECTORS["results_marker"]) or find_frame(
            page, SELECTORS["big_result_ok"]) or fr
        if fr.query_selector(SELECTORS["results_marker"]):
            wait_not_busy(fr, page, dialogs)
            return extract_raw(fr)
        ok = fr.query_selector(SELECTORS["big_result_ok"])
        if ok and ok.is_visible() and not confirmed_big:
            print("  Quest asked to confirm a large result set (>50 classes); confirming.")
            ok.click(); confirmed_big = True
            continue
        msg = page_message(fr)
        if msg:
            if any(p in msg.lower() for p in NO_RESULTS_PATTERNS):
                return []
            if any(p in msg.lower() for p in TOO_MANY_PATTERNS):
                raise TooMany(msg)
            raise StopScrape(f"Quest showed a message instead of results: {msg!r}")
    raise StopScrape("No results appeared within a minute")


EXTRACT_JS = """
([headerSel, sectionSel, dt, rm, ds]) => {
  const out = []; let header = ""; const seen = new Set();
  const txt = id => { const e = document.getElementById(id); return e ? e.innerText : ""; };
  const DATE_RANGE = /\\d{1,4}[\\/.-]\\d{1,2}[\\/.-]\\d{1,4}\\s*-\\s*\\d{1,4}[\\/.-]/;
  for (const el of document.querySelectorAll(headerSel + "," + sectionSel)) {
    if (el.matches(headerSel)) { header = el.innerText.split("\\n")[0]; continue; }
    const n = el.id.split("$").pop();
    if (seen.has(n)) continue;          // link + wrapper share the same index
    seen.add(n);
    const dtId = dt.replace("{n}", n);
    let datesId = ds.replace("{n}", n), dates = txt(datesId);
    if (!dates.trim()) {
      // Find the results row that holds this section's day/time cell, then the
      // innermost id'd cell in it whose text is a date range. Instructor cells
      // are skipped and never read.
      datesId = "";
      let row = el;
      while (row && !(row.tagName === "TR" && row.querySelector(`[id="${dtId}"]`)))
        row = row.parentElement;
      if (row) for (const c of row.querySelectorAll("[id]")) {
        if (c.id.startsWith("MTG_INSTR") || c.querySelector("[id]")) continue;
        const t = c.innerText || "";
        if (DATE_RANGE.test(t)) { dates = t; datesId = c.id; break; }
      }
    }
    out.push({courseHeader: header, sectionText: el.innerText,
              daytime: txt(dtId), room: txt(rm.replace("{n}", n)),
              dates: dates, datesFieldId: datesId});
  }
  return out;
}
"""


def extract_raw(fr: Frame) -> list[dict]:
    return fr.evaluate(EXTRACT_JS, [SELECTORS["course_header"], SELECTORS["section_name"],
                                    SELECTORS["meeting_daytime"], SELECTORS["meeting_room"],
                                    SELECTORS["meeting_dates"]])


# --------------------------------- main ------------------------------------

def print_table(rows: list[dict]):
    cols = [("course", 10), ("component", 4), ("section", 4), ("days", 10),
            ("start", 5), ("end", 5), ("room", 14), ("startDate", 10), ("endDate", 10)]
    print("  ".join(name.upper()[:w].ljust(w) for name, w in cols))
    for r in rows:
        vals = []
        for name, w in cols:
            v = r.get(name)
            if name == "days":
                v = "".join(v) if v else (r["raw"]["daytime"] or "-")
            vals.append(str(v if v is not None else "-")[:w].ljust(w))
        print("  ".join(vals))


def save_subject(term: str, subject: str, raw: list[dict], status: str) -> Path:
    cache_file = QUEST_CACHE / term / f"{subject}.json"
    cache_file.parent.mkdir(parents=True, exist_ok=True)
    cache_file.write_text(json.dumps({
        "scrapedAt": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "term": term, "subject": subject, "status": status, "sections": raw},
        indent=1), encoding="utf-8")
    return cache_file


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--term", help="term code (default: /v3/Terms/current)")
    mode = ap.add_mutually_exclusive_group()
    mode.add_argument("--subject", default="ME", help="search one subject (default ME)")
    mode.add_argument("--all", action="store_true",
                      help="sweep every subject; cached subjects are skipped")
    args = ap.parse_args()

    api = UWApi()
    term = args.term or api.get("Terms/current")["termCode"]
    api_subjects = sorted({s["code"].strip().upper() for s in api.get("Subjects")})

    if args.all:
        sweep(api, term, api_subjects)
        return

    subject = args.subject.upper()
    if subject not in api_subjects:
        sys.exit(f"{subject} is not in /v3/Subjects")
    print(f"Term {term}, subject {subject}")
    cache_file = QUEST_CACHE / term / f"{subject}.json"
    if cache_file.exists():
        print(f"Using cached results from {cache_file} (delete it to re-scrape).")
        report(json.loads(cache_file.read_text(encoding="utf-8"))["sections"])
        return
    with quest_session() as (page, dialogs):
        raw = run_search(page, dialogs, term, subject)
        # Saved while the browser is still open, so closing it can't lose data.
        print(f"\nSaved {len(raw)} sections to {save_subject(term, subject, raw, 'ok')}")
        report(raw)
        wait_enter("Results saved (table above). The browser stays open so you can "
                   "compare; Enter closes it.")


def search_by_course(page, dialogs, term: str, subject: str, catalogs: list[str]) -> list[dict]:
    """Fallback for subjects too big for one search: one search per course number.
    Each course's result is cached so an interrupted run resumes."""
    parts_dir = QUEST_CACHE / term / "_parts" / subject
    parts_dir.mkdir(parents=True, exist_ok=True)
    raw: list[dict] = []
    for j, cat in enumerate(catalogs, 1):
        part = parts_dir / f"{re.sub(r'[^A-Za-z0-9]', '_', cat)}.json"
        if part.exists():
            raw += json.loads(part.read_text(encoding="utf-8"))
            continue
        try:
            got = run_search(page, dialogs, term, subject, ("is exactly", cat))
        except TooMany as e:
            raise StopScrape(f"{subject} {cat} alone is too big for one search: {e}")
        part.write_text(json.dumps(got), encoding="utf-8")
        print(f"      {subject} {cat}: {len(got)} sections ({j}/{len(catalogs)})")
        raw += got
    return raw


def sweep(api: UWApi, term: str, api_subjects: list[str]):
    out_dir = QUEST_CACHE / term
    cached = lambda s: (out_dir / f"{s}.json").exists()
    # Quest-only subjects found in earlier runs, so a resume still covers them.
    extras_file = out_dir / "_quest_only_subjects.json"
    known_extra = json.loads(extras_file.read_text()) if extras_file.exists() else []
    every = sorted(set(api_subjects) | set(known_extra))
    todo = [s for s in every if not cached(s)]
    print(f"Term {term}: {len(api_subjects)} subjects from the API"
          f"{f' + {len(known_extra)} Quest-only' if known_extra else ''}, "
          f"{len(every) - len(todo)} already cached, {len(todo)} to search.")
    if not todo:
        print("Nothing to do. Next: python pipeline/build_rooms.py")
        return

    catalogs: dict[str, list[str]] = {}
    for c in api.get(f"Courses/{term}"):
        catalogs.setdefault(c["subjectCode"].strip().upper(), []).append(
            str(c["catalogNumber"]).strip())

    with quest_session() as (page, dialogs):
        i, started = 0, time.monotonic()
        while i < len(todo):
            subj = todo[i]
            i += 1
            t0 = time.monotonic()
            cats = sorted(set(catalogs.get(subj, [])))
            try:
                if (out_dir / "_parts" / subj).exists():   # resuming a split subject
                    raise TooMany("resuming per-course searches")
                raw, status = run_search(page, dialogs, term, subj), "ok"
            except NotOffered:
                raw, status = [], "not offered in Quest"
            except TooMany:
                print(f"  {subj}: too many for one search; searching its "
                      f"{len(cats)} course numbers one at a time")
                raw = search_by_course(page, dialogs, term, subj, cats)
                status = f"split into {len(cats)} course searches"
            save_subject(term, subj, raw, status)

            # Subjects Quest lists that the API doesn't: add them so nothing is missed.
            extra = [s for s in quest_subject_options
                     if s not in api_subjects and s not in todo and not cached(s)]
            if extra:
                print(f"  Quest lists {len(extra)} subject(s) missing from the API; "
                      f"adding: {', '.join(extra)}")
                todo += extra
                extras_file.write_text(json.dumps(sorted(set(known_extra) | set(extra))))
                known_extra = sorted(set(known_extra) | set(extra))

            avg = (time.monotonic() - started) / i
            eta = avg * (len(todo) - i) / 60
            print(f"[{i}/{len(todo)}] {subj}: {len(raw)} sections ({status}, "
                  f"{time.monotonic() - t0:.0f}s) - about {eta:.0f} min left")
        print(f"\nSweep complete: {len(todo)} subjects saved under {out_dir}")
        print("Next: pipeline/.venv/Scripts/python pipeline/build_rooms.py --term", term)


def report(raw: list[dict]):
    all_rows, warnings = rows_from_raw(raw)
    rows = [r for r in all_rows if not is_tba_room(r["room"])]
    print(f"\n{len(raw)} sections, {len(rows)} meeting rows "
          f"({len(all_rows) - len(rows)} with TBA/blank room ignored)")
    date_ids = {re.sub(r"\$\d+$", "$N", s.get("datesFieldId") or "") for s in raw}
    date_ids.discard("")
    print(f"Dates read from: {', '.join(sorted(date_ids)) if date_ids else 'NOT FOUND on the results page'}\n")
    print_table(rows)
    if warnings:
        print(f"\n{len(warnings)} warning(s):")
        for w in warnings:
            print("  -", w)


@contextmanager
def quest_session():
    """Headed browser with the persistent profile; the user logs in by hand.
    On StopScrape: report, leave the browser open for a look, then exit."""
    dialogs: list[str] = []
    with sync_playwright() as pw:
        ctx = pw.chromium.launch_persistent_context(str(PROFILE_DIR), headless=False)
        page = ctx.pages[0] if ctx.pages else ctx.new_page()

        def on_dialog(d):
            dialogs.append(d.message)
            d.dismiss()
        page.on("dialog", on_dialog)

        try:
            page.goto(QUEST_START_URL, wait_until="domcontentloaded")
            wait_enter("Log in to Quest in the browser window (WatIAM + Duo), "
                       "until you see the Quest home page.")
            check_guards(page, dialogs)
            yield page, dialogs
        except StopScrape as e:
            print(f"\nSTOPPED: {e}\nEverything finished before this point is saved; "
                  "run the same command again to resume.\nThe browser stays open so you can look.")
            wait_enter("Done looking?")
            ctx.close()
            sys.exit(2)
        ctx.close()


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        sys.exit("\nInterrupted. Finished subjects are saved; run again to resume.")
