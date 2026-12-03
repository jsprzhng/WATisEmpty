@echo off
rem Phase 1: scrape one subject (default ME) from Quest for Fall 2026 (term 1269).
rem Extra arguments are passed through, e.g.:  scrape_fall2026.cmd --subject ME
"%~dp0.venv\Scripts\python.exe" "%~dp0quest_scrape.py" --term 1269 %*
