@echo off
rem Phase 1: scrape one subject (default ME) from Quest for Winter 2026 (term 1261).
rem Extra arguments are passed through, e.g.:  scrape_winter2026.cmd --subject ME
"%~dp0.venv\Scripts\python.exe" "%~dp0quest_scrape.py" --term 1261 %*
