#!/usr/bin/env python3
"""Validate a CSV of equipment records and import it into AssetOps through the REST API.

Standard library only (Python 3.10+). The client never touches the database: every check the
server makes is made again by the server, so local validation is a convenience that reports all
problems in one pass instead of one request at a time.

Modes
  --offline   check the file only; no network, no token
  (default)   dry run: check the file, then ask the server which sites exist and which asset
              codes are taken; nothing is written (token scope: assets:read)
  --commit    as the dry run, then create each valid row (token scopes: assets:read assets:write)

The token is read from the ASSETOPS_API_TOKEN environment variable and is never accepted on the
command line, where it would end up in shell history and process listings.

Exit codes: 0 every row is fine (or was imported or already existed), 1 at least one row was
rejected, 2 the run was aborted (bad arguments, unreadable file, authentication or connection
failure) before any further row was processed.
"""

from __future__ import annotations

import argparse
import csv
import datetime as dt
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass, field
from typing import Callable, Iterable

VERSION = "1.0"
TOKEN_ENV = "ASSETOPS_API_TOKEN"

# Mirrors the server's rules (AssetDtos, AssetCategory, Criticality). tests/ checks the enums
# against the Java source so the two cannot drift apart unnoticed.
CODE_PATTERN = re.compile(r"^[A-Za-z0-9][A-Za-z0-9-]{1,39}$")
NAME_MAX = 150
CATEGORIES = ("PUMP", "COMPRESSOR", "GENERATOR", "PRESSURE_SENSOR", "VALVE", "MOTOR", "HEAT_EXCHANGER", "OTHER")
CRITICALITIES = ("LOW", "MEDIUM", "HIGH", "CRITICAL")
# The business timezone is Asia/Kuching, which has no daylight saving: a fixed offset is exact,
# and avoids depending on the tzdata package, which Windows Pythons do not ship.
BUSINESS_TZ = dt.timezone(dt.timedelta(hours=8))

REQUIRED_COLUMNS = ("asset_code", "name", "site_code", "category", "criticality")
OPTIONAL_COLUMNS = ("commissioned_on",)
MAX_ROWS = 5000

RETRYABLE_STATUS = {502, 503, 504}
EXIT_OK, EXIT_REJECTED, EXIT_ABORTED = 0, 1, 2


class Aborted(Exception):
    """The run cannot continue at all (configuration, authentication, connectivity)."""


@dataclass
class Row:
    line: int
    asset_code: str
    name: str
    site_code: str
    category: str
    criticality: str
    commissioned_on: str
    errors: list[str] = field(default_factory=list)
    outcome: str = ""
    detail: str = ""

    @property
    def valid(self) -> bool:
        return not self.errors


# ---- local validation -------------------------------------------------------------------------

def read_rows(path: str) -> list[Row]:
    """Reads and validates the file. Raises Aborted if the file itself is unusable."""
    try:
        # utf-8-sig accepts the byte-order mark that Excel writes.
        with open(path, newline="", encoding="utf-8-sig") as handle:
            reader = csv.DictReader(handle)
            header = [h.strip().lower() for h in (reader.fieldnames or [])]
            missing = [c for c in REQUIRED_COLUMNS if c not in header]
            if missing:
                raise Aborted(f"{path}: missing column(s): {', '.join(missing)}")
            unknown = [h for h in header if h not in REQUIRED_COLUMNS + OPTIONAL_COLUMNS]
            if unknown:
                raise Aborted(f"{path}: unknown column(s): {', '.join(unknown)}")
            reader.fieldnames = header
            rows = []
            for record in reader:
                if len(rows) >= MAX_ROWS:
                    raise Aborted(f"{path}: more than {MAX_ROWS} rows; split the file")
                if None in record:
                    rows.append(_row(reader.line_num, record, ["more values than columns"]))
                    continue
                if all(not (v or "").strip() for v in record.values()):
                    continue  # blank line
                rows.append(_row(reader.line_num, record, []))
    except FileNotFoundError:
        raise Aborted(f"{path}: file not found") from None
    except UnicodeDecodeError:
        raise Aborted(f"{path}: not UTF-8 text") from None
    except csv.Error as e:
        raise Aborted(f"{path}: not a valid CSV file ({e})") from None
    if not rows:
        raise Aborted(f"{path}: no data rows")
    validate(rows)
    return rows


def _row(line: int, record: dict, errors: list[str]) -> Row:
    def value(key: str) -> str:
        raw = record.get(key)
        return raw.strip() if isinstance(raw, str) else ""

    return Row(line=line, asset_code=value("asset_code").upper(), name=value("name"),
               site_code=value("site_code").upper(), category=value("category").upper(),
               criticality=value("criticality").upper(), commissioned_on=value("commissioned_on"),
               errors=list(errors))


def validate(rows: list[Row], today: dt.date | None = None) -> None:
    today = today or dt.datetime.now(BUSINESS_TZ).date()
    first_line: dict[str, int] = {}
    for row in rows:
        if row.errors:
            continue
        if not row.asset_code:
            row.errors.append("asset_code is required")
        elif not CODE_PATTERN.match(row.asset_code):
            row.errors.append("asset_code must be 2-40 letters, digits or hyphens, starting with a letter or digit")
        elif row.asset_code in first_line:
            row.errors.append(f"asset_code repeats line {first_line[row.asset_code]}")
        else:
            first_line[row.asset_code] = row.line
        if not row.name:
            row.errors.append("name is required")
        elif len(row.name) > NAME_MAX:
            row.errors.append(f"name is longer than {NAME_MAX} characters")
        if not row.site_code:
            row.errors.append("site_code is required")
        if row.category not in CATEGORIES:
            row.errors.append(f"category must be one of {', '.join(CATEGORIES)}")
        if row.criticality not in CRITICALITIES:
            row.errors.append(f"criticality must be one of {', '.join(CRITICALITIES)}")
        if row.commissioned_on:
            try:
                commissioned = dt.date.fromisoformat(row.commissioned_on)
            except ValueError:
                row.errors.append("commissioned_on must be a date in YYYY-MM-DD form")
            else:
                if commissioned > today:
                    row.errors.append("commissioned_on cannot be in the future")


# ---- API access -------------------------------------------------------------------------------

class ApiClient:
    """A small JSON client: bearer token, timeouts, problem-detail errors, bounded retries."""

    def __init__(self, base_url: str, token: str, timeout: float = 10.0, retries: int = 3,
                 sleep: Callable[[float], None] = time.sleep):
        self.base_url = base_url.rstrip("/")
        self._token = token
        self.timeout = timeout
        self.retries = retries
        self._sleep = sleep

    def get(self, path: str, params: dict | None = None):
        query = "?" + urllib.parse.urlencode(params) if params else ""
        status, body = self._request("GET", path + query)
        if status != 200:
            raise Aborted(f"GET {path} returned HTTP {status}: {problem_text(body)}")
        return body

    def post(self, path: str, payload: dict) -> tuple[int, object, int]:
        """Returns (status, body, attempts). 4xx answers are returned for the caller to interpret."""
        return self._request("POST", path, payload, with_attempts=True)

    def _request(self, method: str, path: str, payload: dict | None = None, with_attempts: bool = False):
        data = None if payload is None else json.dumps(payload).encode("utf-8")
        headers = {"Authorization": f"Bearer {self._token}", "Accept": "application/json",
                   "User-Agent": f"assetops-import/{VERSION}"}
        if data is not None:
            headers["Content-Type"] = "application/json"
        attempt = 0
        while True:
            attempt += 1
            request = urllib.request.Request(self.base_url + path, data=data, headers=headers, method=method)
            try:
                with urllib.request.urlopen(request, timeout=self.timeout) as response:
                    result = (response.status, parse_json(response.read()))
                    break
            except urllib.error.HTTPError as e:
                body = parse_json(e.read())
                if e.code == 401:
                    raise Aborted("the API token was refused (HTTP 401): it is wrong, expired or revoked, "
                                  "or its owner's account is disabled") from None
                if e.code == 403:
                    raise Aborted(f"{method} {path.split('?')[0]} is not allowed for this token (HTTP 403): "
                                  "check the token's scopes and that its owner is an admin or supervisor") from None
                if e.code in RETRYABLE_STATUS and attempt <= self.retries:
                    self._backoff(attempt)
                    continue
                if e.code >= 500:
                    raise Aborted(f"server error HTTP {e.code} on {method} {path.split('?')[0]}") from None
                result = (e.code, body)
                break
            except (urllib.error.URLError, TimeoutError, ConnectionError) as e:
                if attempt <= self.retries:
                    self._backoff(attempt)
                    continue
                reason = getattr(e, "reason", e)
                raise Aborted(f"cannot reach {self.base_url} ({reason})") from None
        return (*result, attempt) if with_attempts else result

    def _backoff(self, attempt: int) -> None:
        self._sleep(min(0.5 * 2 ** (attempt - 1), 4.0))


def parse_json(raw: bytes):
    if not raw:
        return None
    try:
        return json.loads(raw.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError):
        return None


def problem_text(body) -> str:
    """Turns an RFC 9457 problem body into one line, including per-field errors."""
    if not isinstance(body, dict):
        return "no details"
    text = str(body.get("detail") or body.get("title") or "no details")
    errors = body.get("errors")
    if isinstance(errors, dict) and errors:
        text += " (" + "; ".join(f"{k}: {v}" for k, v in sorted(errors.items())) + ")"
    return text


# ---- import -----------------------------------------------------------------------------------

def check_against_server(client: ApiClient, rows: list[Row]) -> dict[str, int]:
    """Marks rows whose site is unknown or whose code is taken. Returns site code -> id."""
    sites = {str(s["code"]).upper(): int(s["id"]) for s in client.get("/api/v1/sites")}
    for row in rows:
        if not row.valid:
            continue
        if row.site_code not in sites:
            row.errors.append(f"site {row.site_code} does not exist")
            continue
        if asset_exists(client, row.asset_code):
            row.outcome, row.detail = "exists", "asset code already registered; skipped"
    return sites


def asset_exists(client: ApiClient, code: str) -> bool:
    # q matches codes and names containing the text, so compare the code exactly.
    page = client.get("/api/v1/assets", {"q": code, "size": 100})
    return any(str(a.get("assetCode", "")).upper() == code for a in page.get("content", []))


def import_rows(client: ApiClient, rows: list[Row], sites: dict[str, int]) -> None:
    """Creates each valid row on its own. A rejected row does not stop the others."""
    for row in rows:
        if not row.valid or row.outcome == "exists":
            continue
        payload = {"assetCode": row.asset_code, "name": row.name, "siteId": sites[row.site_code],
                   "category": row.category, "criticality": row.criticality}
        if row.commissioned_on:
            payload["commissionedOn"] = row.commissioned_on
        status, body, attempts = client.post("/api/v1/assets", payload)
        if status == 201:
            row.outcome, row.detail = "created", f"id {body.get('id')}" if isinstance(body, dict) else ""
        elif status == 409 and attempts > 1:
            # An earlier attempt may have succeeded before its response was lost.
            row.outcome, row.detail = "exists", "already registered after a retried request; check it"
        elif status == 409:
            row.outcome, row.detail = "exists", "asset code registered meanwhile; skipped"
        else:
            row.errors.append(f"server rejected the row (HTTP {status}): {problem_text(body)}")


# ---- reporting --------------------------------------------------------------------------------

def outcome_of(row: Row, mode: str) -> tuple[str, str]:
    if row.errors:
        return "rejected", "; ".join(row.errors)
    if row.outcome:
        return row.outcome, row.detail
    return ("valid", "") if mode == "offline" else ("would create", "") if mode == "dry-run" else ("not processed", "")


def write_report(path: str, rows: Iterable[Row], mode: str) -> None:
    with open(path, "w", newline="", encoding="utf-8") as handle:
        writer = csv.writer(handle)
        writer.writerow(["line", "asset_code", "outcome", "detail"])
        for row in rows:
            outcome, detail = outcome_of(row, mode)
            writer.writerow([row.line, safe_cell(row.asset_code), outcome, safe_cell(detail)])


def safe_cell(value: str) -> str:
    """Stops a spreadsheet from treating a value as a formula (same rule as the server's CSV export)."""
    return "'" + value if value[:1] in ("=", "+", "-", "@", "\t", "\r") else value


def print_summary(rows: list[Row], mode: str, out) -> None:
    counts: dict[str, int] = {}
    for row in rows:
        outcome, detail = outcome_of(row, mode)
        counts[outcome] = counts.get(outcome, 0) + 1
        if outcome not in ("valid", "would create", "created"):
            print(f"  line {row.line} {row.asset_code or '(no code)'}: {outcome}: {detail}", file=out)
    summary = ", ".join(f"{n} {k}" for k, n in sorted(counts.items()))
    print(f"{mode}: {len(rows)} row(s): {summary}", file=out)


# ---- command line -----------------------------------------------------------------------------

def parse_args(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Validate and import assets into AssetOps.")
    parser.add_argument("csv_file", help="UTF-8 CSV with columns " + ", ".join(REQUIRED_COLUMNS + OPTIONAL_COLUMNS))
    parser.add_argument("--base-url", default=os.environ.get("ASSETOPS_BASE_URL", "http://localhost:8080"),
                        help="application URL including any context path (env ASSETOPS_BASE_URL)")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--offline", action="store_true", help="validate the file only, without the server")
    mode.add_argument("--commit", action="store_true", help="create the assets (default is a dry run)")
    parser.add_argument("--report", help="write a per-row result CSV to this path")
    parser.add_argument("--timeout", type=float, default=10.0, help="seconds per request (default 10)")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None, out=None, err=None, env=None,
         client_factory: Callable[..., ApiClient] = ApiClient) -> int:
    out = out or sys.stdout
    err = err or sys.stderr
    env = os.environ if env is None else env
    args = parse_args(sys.argv[1:] if argv is None else argv)
    mode = "offline" if args.offline else "commit" if args.commit else "dry-run"
    rows: list[Row] = []
    try:
        rows = read_rows(args.csv_file)
        if mode != "offline" and any(r.valid for r in rows):
            token = env.get(TOKEN_ENV, "").strip()
            if not token:
                raise Aborted(f"set {TOKEN_ENV} to an API token (or use --offline)")
            parsed = urllib.parse.urlparse(args.base_url)
            if parsed.scheme not in ("http", "https") or not parsed.netloc:
                raise Aborted(f"--base-url must be an http(s) URL, got {args.base_url!r}")
            if parsed.scheme == "http" and parsed.hostname not in ("localhost", "127.0.0.1", "::1"):
                print("warning: plain HTTP sends the token unencrypted; use https outside a local machine",
                      file=err)
            client = client_factory(args.base_url, token, timeout=args.timeout)
            sites = check_against_server(client, rows)
            if mode == "commit":
                import_rows(client, rows, sites)
    except Aborted as e:
        print(f"aborted: {e}", file=err)
        for row in rows:
            if row.valid and not row.outcome:
                row.outcome, row.detail = "not processed", "run aborted"
        if rows:
            print_summary(rows, mode, out)
            if args.report:
                write_report(args.report, rows, mode)
        return EXIT_ABORTED
    print_summary(rows, mode, out)
    if args.report:
        write_report(args.report, rows, mode)
    return EXIT_REJECTED if any(r.errors for r in rows) else EXIT_OK


if __name__ == "__main__":
    sys.exit(main())
