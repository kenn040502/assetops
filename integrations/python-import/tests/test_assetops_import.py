"""Tests for assetops_import. Standard library only: python -m unittest discover -s tests

A small in-process HTTP server plays the AssetOps API, so requests, headers, status codes, retries
and timeouts go over a real socket rather than through mocks.
"""

import csv
import datetime as dt
import io
import json
import os
import re
import socket
import sys
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))

import assetops_import as tool  # noqa: E402

TOKEN = "aop_" + "T" * 43
JAVA_ASSET_PACKAGE = HERE.parents[2] / "src" / "main" / "java" / "com" / "portfolio" / "assetops" / "asset"


class FakeApi:
    """State and behaviour of the fake server. Failure injection is per test."""

    def __init__(self):
        self.sites = [{"id": 1, "code": "MIRI-01", "name": "Miri"}, {"id": 2, "code": "BTU-02", "name": "Bintulu"}]
        self.assets = {"EXIST-1": {"id": 10, "assetCode": "EXIST-1"}}
        self.requests = []
        self.scopes = {"assets:read", "assets:write"}
        self.fail_next = []          # statuses to return before behaving normally
        self.drop_post_response = 0  # create the asset, then answer 503 (lost response)
        self.next_id = 100

    def handle(self, method, path, params, headers, body):
        self.requests.append((method, path, params, headers, body))
        if headers.get("Authorization") != f"Bearer {TOKEN}":
            return 401, {"status": 401, "detail": "invalid token"}
        if self.fail_next:
            return self.fail_next.pop(0), {"status": 503}
        if method == "GET" and path == "/api/v1/sites":
            return (200, self.sites) if "assets:read" in self.scopes else (403, {"status": 403})
        if method == "GET" and path == "/api/v1/assets":
            q = params.get("q", [""])[0].upper()
            content = [a for code, a in self.assets.items() if q in code]
            return 200, {"content": content, "page": 0, "size": 100, "totalElements": len(content), "totalPages": 1}
        if method == "POST" and path == "/api/v1/assets":
            if "assets:write" not in self.scopes:
                return 403, {"status": 403}
            data = json.loads(body)
            if data["assetCode"] in self.assets:
                return 409, {"status": 409, "detail": "An asset with this code already exists"}
            if data["name"] == "server says no":
                return 400, {"status": 400, "detail": "Validation failed", "errors": {"name": "is not allowed"}}
            self.next_id += 1
            self.assets[data["assetCode"]] = {"id": self.next_id, **data}
            if self.drop_post_response:
                self.drop_post_response -= 1
                return 503, None
            return 201, {"id": self.next_id, **data}
        return 404, {"status": 404}

    def posts(self):
        return [r for r in self.requests if r[0] == "POST"]


def make_handler(api):
    class Handler(BaseHTTPRequestHandler):
        def _dispatch(self, method):
            url = urlparse(self.path)
            length = int(self.headers.get("Content-Length") or 0)
            body = self.rfile.read(length).decode("utf-8") if length else None
            status, payload = api.handle(method, url.path, parse_qs(url.query), dict(self.headers), body)
            raw = b"" if payload is None else json.dumps(payload).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

        def do_GET(self):
            self._dispatch("GET")

        def do_POST(self):
            self._dispatch("POST")

        def log_message(self, *args):
            pass

    return Handler


class ImportTestCase(unittest.TestCase):

    def setUp(self):
        self.api = FakeApi()
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), make_handler(self.api))
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.base_url = f"http://127.0.0.1:{self.server.server_address[1]}"
        self.tmp = tempfile.TemporaryDirectory()

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.tmp.cleanup()

    def write_csv(self, text, name="assets.csv", encoding="utf-8"):
        path = os.path.join(self.tmp.name, name)
        with open(path, "w", encoding=encoding, newline="") as handle:
            handle.write(text)
        return path

    def run_tool(self, *args, token=TOKEN, base_url=None):
        out, err = io.StringIO(), io.StringIO()
        env = {} if token is None else {tool.TOKEN_ENV: token}
        no_wait = lambda *a, **k: tool.ApiClient(*a, sleep=lambda s: None, **k)  # noqa: E731
        code = tool.main(["--base-url", base_url or self.base_url, *args], out=out, err=err, env=env,
                         client_factory=no_wait)
        return code, out.getvalue(), err.getvalue()


HEADER = "asset_code,name,site_code,category,criticality,commissioned_on\n"
GOOD = HEADER + "new-1,Feed pump,miri-01,pump,high,2024-05-01\nNEW-2,Air compressor,BTU-02,COMPRESSOR,LOW,\n"


class LocalValidationTest(ImportTestCase):

    def test_every_problem_in_the_file_is_reported_in_one_pass(self):
        tomorrow = (dt.datetime.now(tool.BUSINESS_TZ).date() + dt.timedelta(days=1)).isoformat()
        path = self.write_csv(HEADER
                              + "A,Too short code,MIRI-01,PUMP,LOW,\n"
                              + "OK-1,Fine,MIRI-01,PUMP,LOW,\n"
                              + "ok-1,Duplicate in file,MIRI-01,PUMP,LOW,\n"
                              + "OK-2,,MIRI-01,BOILER,EXTREME,2024-13-01\n"
                              + f"OK-3,Future,MIRI-01,PUMP,LOW,{tomorrow}\n"
                              + "OK-4," + "x" * 151 + ",MIRI-01,PUMP,LOW,\n"
                              + "OK-5,Too many,MIRI-01,PUMP,LOW,,extra\n"
                              + ",,,,,\n")
        report = os.path.join(self.tmp.name, "report.csv")
        code, out, _ = self.run_tool(path, "--offline", "--report", report)
        self.assertEqual(code, tool.EXIT_REJECTED)
        self.assertEqual(self.api.requests, [], "offline mode must not touch the network")
        with open(report, encoding="utf-8") as handle:
            rows = {r["line"]: r for r in csv.DictReader(handle)}
        self.assertEqual(rows["2"]["outcome"], "rejected")
        self.assertIn("2-40 letters", rows["2"]["detail"])
        self.assertEqual(rows["3"]["outcome"], "valid")
        self.assertIn("repeats line 3", rows["4"]["detail"])
        for expected in ("name is required", "category must be", "criticality must be", "YYYY-MM-DD"):
            self.assertIn(expected, rows["5"]["detail"])
        self.assertIn("cannot be in the future", rows["6"]["detail"])
        self.assertIn("longer than 150", rows["7"]["detail"])
        self.assertIn("more values than columns", rows["8"]["detail"])
        self.assertNotIn("9", rows, "blank rows are ignored")
        self.assertIn("offline: 7 row(s): 6 rejected, 1 valid", out)

    def test_file_level_problems_abort(self):
        cases = {
            "asset_code,name\nX1,Y\n": "missing column(s): site_code, category, criticality",
            HEADER.rstrip("\n") + ",owner\nX1,Y,S,PUMP,LOW,,me\n": "unknown column(s): owner",
            HEADER: "no data rows",
        }
        for text, message in cases.items():
            with self.subTest(message=message):
                code, _, err = self.run_tool(self.write_csv(text), "--offline")
                self.assertEqual(code, tool.EXIT_ABORTED)
                self.assertIn(message, err)
        code, _, err = self.run_tool(os.path.join(self.tmp.name, "nope.csv"), "--offline")
        self.assertEqual((code, "file not found" in err), (tool.EXIT_ABORTED, True))
        code, _, err = self.run_tool(self.write_csv(GOOD, encoding="utf-16"), "--offline")
        self.assertEqual(code, tool.EXIT_ABORTED)

    def test_excel_byte_order_mark_and_mixed_case_headers_are_accepted(self):
        path = self.write_csv("﻿" + HEADER.upper() + "X-1,Pump,MIRI-01,PUMP,LOW,\n")
        code, out, _ = self.run_tool(path, "--offline")
        self.assertEqual(code, tool.EXIT_OK, out)

    def test_enumerations_match_the_java_source(self):
        def constants(name):
            source = (JAVA_ASSET_PACKAGE / f"{name}.java").read_text(encoding="utf-8")
            return tuple(re.findall(r"^\s+([A-Z][A-Z_]+)\(", source, re.MULTILINE))

        self.assertEqual(tool.CATEGORIES, constants("AssetCategory"))
        self.assertEqual(tool.CRITICALITIES, constants("Criticality"))
        source = (JAVA_ASSET_PACKAGE / "AssetDtos.java").read_text(encoding="utf-8")
        self.assertIn(f'CODE_PATTERN = "{tool.CODE_PATTERN.pattern}"', source)


class ServerTest(ImportTestCase):

    def test_dry_run_checks_sites_and_existing_codes_but_writes_nothing(self):
        path = self.write_csv(GOOD + "EXIST-1,Already there,MIRI-01,PUMP,LOW,\nNEW-3,Unknown site,KCH-09,PUMP,LOW,\n")
        code, out, _ = self.run_tool(path)
        self.assertEqual(code, tool.EXIT_REJECTED)
        self.assertEqual(self.api.posts(), [])
        self.assertIn("EXIST-1: exists", out)
        self.assertIn("NEW-3: rejected: site KCH-09 does not exist", out)
        self.assertIn("dry-run: 4 row(s): 1 exists, 1 rejected, 2 would create", out)

    def test_commit_creates_valid_rows_and_a_rerun_is_harmless(self):
        path = self.write_csv(GOOD)
        code, out, _ = self.run_tool(path, "--commit")
        self.assertEqual(code, tool.EXIT_OK, out)
        self.assertIn("commit: 2 row(s): 2 created", out)
        first = json.loads(self.api.posts()[0][4])
        self.assertEqual(first, {"assetCode": "NEW-1", "name": "Feed pump", "siteId": 1, "category": "PUMP",
                                 "criticality": "HIGH", "commissionedOn": "2024-05-01"})
        self.assertNotIn("commissionedOn", json.loads(self.api.posts()[1][4]))

        code, out, _ = self.run_tool(path, "--commit")
        self.assertEqual(code, tool.EXIT_OK)
        self.assertIn("commit: 2 row(s): 2 exists", out)
        self.assertEqual(len(self.api.posts()), 2, "existing codes are not posted again")

    def test_a_rejected_row_does_not_stop_the_others(self):
        path = self.write_csv(HEADER + "N-1,server says no,MIRI-01,PUMP,LOW,\nN-2,Fine,MIRI-01,PUMP,LOW,\n")
        report = os.path.join(self.tmp.name, "r.csv")
        code, out, _ = self.run_tool(path, "--commit", "--report", report)
        self.assertEqual(code, tool.EXIT_REJECTED)
        self.assertIn("HTTP 400): Validation failed (name: is not allowed)", out)
        self.assertIn("N-2", self.api.assets)

    def test_transient_failures_are_retried(self):
        self.api.fail_next = [503, 502]
        code, out, _ = self.run_tool(self.write_csv(GOOD), "--commit")
        self.assertEqual(code, tool.EXIT_OK, out)
        self.assertIn("2 created", out)

    def test_a_lost_create_response_is_reported_honestly(self):
        self.api.drop_post_response = 1
        code, out, _ = self.run_tool(self.write_csv(HEADER + "N-9,Pump,MIRI-01,PUMP,LOW,\n"), "--commit")
        self.assertEqual(code, tool.EXIT_OK)
        self.assertIn("already registered after a retried request; check it", out)
        self.assertEqual(len(self.api.posts()), 2)

    def test_persistent_server_errors_abort_and_mark_the_rest_unprocessed(self):
        self.api.fail_next = [503] * 10
        report = os.path.join(self.tmp.name, "r.csv")
        code, _, err = self.run_tool(self.write_csv(GOOD), "--commit", "--report", report)
        self.assertEqual(code, tool.EXIT_ABORTED)
        self.assertIn("server error HTTP 503", err)
        with open(report, encoding="utf-8") as handle:
            self.assertEqual({r["outcome"] for r in csv.DictReader(handle)}, {"not processed"})

    def test_authentication_and_scope_failures_abort_with_advice(self):
        code, _, err = self.run_tool(self.write_csv(GOOD), "--commit", token="aop_" + "W" * 43)
        self.assertEqual(code, tool.EXIT_ABORTED)
        self.assertIn("HTTP 401", err)

        self.api.scopes = {"assets:read"}
        code, _, err = self.run_tool(self.write_csv(GOOD), "--commit")
        self.assertEqual(code, tool.EXIT_ABORTED)
        self.assertIn("not allowed for this token (HTTP 403)", err)
        self.assertEqual(self.api.assets.keys(), {"EXIST-1"})

    def test_missing_token_bad_url_and_unreachable_server_abort(self):
        path = self.write_csv(GOOD)
        code, _, err = self.run_tool(path, token=None)
        self.assertEqual(code, tool.EXIT_ABORTED)
        self.assertIn(tool.TOKEN_ENV, err)
        code, _, err = self.run_tool(path, base_url="ftp://example")
        self.assertEqual(code, tool.EXIT_ABORTED)
        with socket.socket() as probe:
            probe.bind(("127.0.0.1", 0))
            free_port = probe.getsockname()[1]
        code, _, err = self.run_tool(path, base_url=f"http://127.0.0.1:{free_port}")
        self.assertEqual(code, tool.EXIT_ABORTED)
        self.assertIn("cannot reach", err)

    def test_plain_http_to_a_remote_host_warns(self):
        # 192.0.2.1 is a documentation address (RFC 5737): nothing answers, so keep the timeout short.
        code, _, err = self.run_tool(self.write_csv(GOOD), "--timeout", "0.2", base_url="http://192.0.2.1:9")
        self.assertEqual(code, tool.EXIT_ABORTED)
        self.assertIn("plain HTTP sends the token unencrypted", err)

    def test_the_token_is_sent_as_a_bearer_header_and_never_printed(self):
        report = os.path.join(self.tmp.name, "r.csv")
        code, out, err = self.run_tool(self.write_csv(GOOD), "--commit", "--report", report)
        self.assertEqual(code, tool.EXIT_OK)
        self.assertTrue(all(r[3]["Authorization"] == f"Bearer {TOKEN}" for r in self.api.requests))
        with open(report, encoding="utf-8") as handle:
            written = handle.read()
        for text in (out, err, written):
            self.assertNotIn(TOKEN, text)

    def test_report_cells_cannot_become_formulas(self):
        self.assertEqual(tool.safe_cell("=1+1"), "'=1+1")
        self.assertEqual(tool.safe_cell("@SUM(A1)"), "'@SUM(A1)")
        self.assertEqual(tool.safe_cell("PUMP-1"), "PUMP-1")


if __name__ == "__main__":
    unittest.main()
