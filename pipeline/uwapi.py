"""Minimal, polite client for the UW Open Data API v3.

The API key is read from pipeline/.env (UW_API_KEY) or the environment.
It is never printed, logged, or written anywhere else.
Raw responses are cached as JSON under pipeline/cache/ (gitignored).
"""
from __future__ import annotations

import json
import os
import re
import sys
import time
from pathlib import Path

import requests

BASE_URL = "https://openapi.data.uwaterloo.ca/v3"
PIPELINE_DIR = Path(__file__).resolve().parent
CACHE_DIR = PIPELINE_DIR / "cache"
ENV_FILE = PIPELINE_DIR / ".env"

REQUEST_DELAY_S = 0.25   # pause between live (non-cached) requests
MAX_RETRIES = 5
TIMEOUT_S = 30


def _load_api_key() -> str:
    key = os.environ.get("UW_API_KEY", "").strip()
    if not key and ENV_FILE.exists():
        for line in ENV_FILE.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            name, _, value = line.partition("=")
            if name.strip().removeprefix("export ").strip() == "UW_API_KEY":
                key = value.strip().strip('"').strip("'")
                break
    if not key:
        sys.exit("UW_API_KEY not found in environment or pipeline/.env")
    return key


class NotFound(Exception):
    """The API returned 404 (it does this for e.g. courses with no schedule)."""


class UWApi:
    def __init__(self, use_cache: bool = True, refresh: bool = False):
        self._session = requests.Session()
        self._session.headers.update({
            "x-api-key": _load_api_key(),
            "Accept": "application/json",
            "User-Agent": "WATisEmpty-pipeline",
        })
        self.use_cache = use_cache
        self.refresh = refresh
        self.live_requests = 0
        self.cache_hits = 0
        self._last_request = 0.0

    @staticmethod
    def _cache_path(path: str) -> Path:
        safe = re.sub(r"[^A-Za-z0-9._-]+", "_", path.strip("/"))
        return CACHE_DIR / f"{safe}.json"

    def get(self, path: str):
        """GET {BASE_URL}/{path}; returns parsed JSON. Raises NotFound on 404."""
        cache_file = self._cache_path(path)
        if self.use_cache and not self.refresh and cache_file.exists():
            self.cache_hits += 1
            cached = json.loads(cache_file.read_text(encoding="utf-8"))
            if cached.get("status") == 404:
                raise NotFound(path)
            return cached["body"]

        url = f"{BASE_URL}/{path.lstrip('/')}"
        for attempt in range(MAX_RETRIES):
            wait = REQUEST_DELAY_S - (time.monotonic() - self._last_request)
            if wait > 0:
                time.sleep(wait)
            self._last_request = time.monotonic()
            try:
                resp = self._session.get(url, timeout=TIMEOUT_S)
            except requests.RequestException as exc:
                err = f"{type(exc).__name__}"
            else:
                self.live_requests += 1
                if resp.status_code == 200:
                    body = resp.json()
                    self._write_cache(cache_file, 200, body)
                    return body
                if resp.status_code == 404:
                    self._write_cache(cache_file, 404, None)
                    raise NotFound(path)
                if resp.status_code in (401, 403):
                    sys.exit(f"API rejected the key (HTTP {resp.status_code}) for {path}")
                err = f"HTTP {resp.status_code}"
            backoff = min(60, 2 ** attempt)
            print(f"  ! {path}: {err}; retry {attempt + 1}/{MAX_RETRIES} in {backoff}s",
                  file=sys.stderr)
            time.sleep(backoff)
        raise RuntimeError(f"Giving up on {path} after {MAX_RETRIES} attempts")

    def _write_cache(self, cache_file: Path, status: int, body) -> None:
        if not self.use_cache:
            return
        CACHE_DIR.mkdir(parents=True, exist_ok=True)
        cache_file.write_text(json.dumps({"status": status, "body": body}),
                              encoding="utf-8")
