@echo off
rem Full Quest sweep for Fall 2026 (term 1269), then build data\rooms.json
rem with rooms in every building.
rem Safe to re-run: finished subjects are cached and skipped, so it resumes.
"%~dp0.venv\Scripts\python.exe" "%~dp0quest_scrape.py" --term 1269 --all && ^
"%~dp0.venv\Scripts\python.exe" "%~dp0build_rooms.py" --term 1269 --all-buildings %*
