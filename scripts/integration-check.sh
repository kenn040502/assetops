#!/usr/bin/env bash
# End-to-end check of the Phase 7 integrations against a running AssetOps (demo profile):
# API tokens issued through the web UI, the Python import client and the PHP reporting client.
#
#   DEMO_USER_PASSWORD=... scripts/integration-check.sh http://localhost:8080
#
# Needs curl, Python 3.10+, PHP 8.3+ and `composer install` already run in integrations/php-reporting.
# It creates two tokens (one is revoked at the end) and two assets named IMP-<random>-1/2; run it
# against demo or test instances only. Exit code 0 only if every check passes.
set -uo pipefail

BASE="${1:?usage: integration-check.sh BASE_URL (including any context path)}"
BASE="${BASE%/}"
PW="${DEMO_USER_PASSWORD:?set DEMO_USER_PASSWORD}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PY="${PYTHON:-python3}"
command -v "$PY" >/dev/null 2>&1 || PY=python
PHP_PORT="${PHP_PORT:-8099}"
WORK="$(mktemp -d)"
PHP_PID=""
cleanup() { [ -n "$PHP_PID" ] && kill "$PHP_PID" 2>/dev/null; rm -rf "$WORK"; }
trap cleanup EXIT
FAILED=0

pass() { printf 'PASS  %s\n' "$1"; }
fail() { printf 'FAIL  %s\n' "$1"; FAILED=$((FAILED + 1)); }
check() { if [ "$2" = "$3" ]; then pass "$1"; else fail "$1 (expected $2, got $3)"; fi; }
contains() { if grep -q -- "$2" "$3"; then pass "$1"; else fail "$1 ('$2' not found)"; sed 's/^/      /' "$3" | head -8; fi; }
csrf_from() { grep -o 'name="_csrf" value="[^"]*"' "$1" | head -1 | sed 's/.*value="//; s/"$//'; }

JAR="$WORK/jar"
login() {
    curl -s -c "$JAR" "$BASE/login" -o "$WORK/login.html"
    curl -s -o /dev/null -b "$JAR" -c "$JAR" --data-urlencode "username=supervisor@assetops.test" \
        --data-urlencode "password=$PW" --data-urlencode "_csrf=$(csrf_from "$WORK/login.html")" "$BASE/login"
}
issue() { # issue <name> <scope>... -> token on stdout
    local name="$1"; shift
    curl -s -b "$JAR" -c "$JAR" "$BASE/api-tokens" -o "$WORK/tokens.html"
    local args=(--data-urlencode "_csrf=$(csrf_from "$WORK/tokens.html")" --data-urlencode "name=$name" -d expiresInDays=7)
    for s in "$@"; do args+=(-d "scopes=$s"); done
    curl -s -b "$JAR" -c "$JAR" -D "$WORK/issue.headers" "${args[@]}" "$BASE/api-tokens" \
        | grep -oE 'aop_[A-Za-z0-9_-]{43}' | head -1
}
import() { # import <token> <args...> -> output in $WORK/out, exit code echoed
    ASSETOPS_BASE_URL="$BASE" ASSETOPS_API_TOKEN="$1" "$PY" "$ROOT/integrations/python-import/assetops_import.py" \
        "${@:2}" >"$WORK/out" 2>&1
    echo $?
}

echo "Integration check against $BASE"

# --- tokens -----------------------------------------------------------------------------------
login
IMPORT_TOKEN="$(issue "integration-check import" ASSETS_READ ASSETS_WRITE)"
REPORT_TOKEN="$(issue "integration-check reporting" REPORTS_READ ASSETS_READ)"
if [ -n "$IMPORT_TOKEN" ] && [ -n "$REPORT_TOKEN" ]; then pass "two tokens issued through the web UI"; else fail "token issue"; fi
if grep -qi '^cache-control: no-store' "$WORK/issue.headers"; then pass "token page is no-store"; else fail "token page cacheable"; fi
check "token reads /api/v1/me" 200 "$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $REPORT_TOKEN" "$BASE/api/v1/me")"
check "reporting token cannot list work orders" 403 \
    "$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $REPORT_TOKEN" "$BASE/api/v1/work-orders")"
check "bogus token -> 401" 401 \
    "$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer aop_$(printf 'A%.0s' $(seq 43))" "$BASE/api/v1/me")"

# --- Python import ----------------------------------------------------------------------------
SUFFIX="$(date +%s | tail -c 7)$RANDOM"
CSV="$WORK/assets.csv"
{
    echo "asset_code,name,site_code,category,criticality,commissioned_on"
    echo "IMP-$SUFFIX-1,Integration check pump,RSP,PUMP,HIGH,2024-01-15"
    echo "IMP-$SUFFIX-2,Integration check valve,EFC,VALVE,LOW,"
    echo "NBK-P-101,Feed water centrifugal pump A,NBK,PUMP,CRITICAL,2016-03-14"
} >"$CSV"

check "offline validation of invalid-assets.csv exits 1" 1 \
    "$(import "" "$ROOT/integrations/python-import/invalid-assets.csv" --offline)"
contains "offline validation reports 4 rejected rows" "4 rejected, 1 valid" "$WORK/out"
check "dry run exits 0" 0 "$(import "$IMPORT_TOKEN" "$CSV")"
contains "dry run: 2 to create, 1 existing" "1 exists, 2 would create" "$WORK/out"
check "commit exits 0" 0 "$(import "$IMPORT_TOKEN" "$CSV" --commit)"
contains "commit created 2" "2 created, 1 exists" "$WORK/out"
check "rerun exits 0" 0 "$(import "$IMPORT_TOKEN" "$CSV" --commit)"
contains "rerun skips all 3" "3 exists" "$WORK/out"
found="$(curl -s -H "Authorization: Bearer $IMPORT_TOKEN" "$BASE/api/v1/assets?q=IMP-$SUFFIX" | grep -o '"assetCode":"IMP-[^"]*"' | wc -l | tr -d ' ')"
check "imported assets are in the register" 2 "$found"
sed -i "s/IMP-$SUFFIX-2/IMP-$SUFFIX-3/" "$CSV"
check "read-only token cannot import (exit 2)" 2 "$(import "$REPORT_TOKEN" "$CSV" --commit)"
contains "and says why" "not allowed for this token (HTTP 403)" "$WORK/out"
if grep -q -- "$IMPORT_TOKEN" "$WORK/out"; then fail "token printed by the import client"; else pass "token not printed"; fi

# --- PHP reporting client ---------------------------------------------------------------------
PHP_DIR="$ROOT/integrations/php-reporting"
if [ ! -d "$PHP_DIR/vendor" ]; then
    fail "integrations/php-reporting/vendor missing: run composer install first"
else
    # Environment variables take precedence over any local .env, so the operator's file is untouched.
    ( cd "$PHP_DIR" && APP_KEY="base64:$(head -c 32 /dev/urandom | base64)" APP_ENV=local APP_DEBUG=false \
        SESSION_DRIVER=array CACHE_STORE=array ASSETOPS_BASE_URL="$BASE" ASSETOPS_API_TOKEN="$REPORT_TOKEN" \
        REPORTING_BASIC_AUTH_USER= REPORTING_BASIC_AUTH_PASSWORD= \
        exec php artisan serve --host=127.0.0.1 --port="$PHP_PORT" >"$WORK/php.log" 2>&1 ) &
    PHP_PID=$!
    P="http://127.0.0.1:$PHP_PORT"
    for _ in $(seq 1 30); do curl -s -o /dev/null "$P/up" && break; sleep 1; done
    check "reporting page" 200 "$(curl -s -o "$WORK/report.html" -w '%{http_code}' "$P/")"
    contains "reporting page shows figures" "active assets" "$WORK/report.html"
    api_active="$(curl -s -H "Authorization: Bearer $REPORT_TOKEN" "$BASE/api/v1/reports/summary" | grep -o '"activeAssets":[0-9]*' | cut -d: -f2)"
    contains "figures match the API (activeAssets=$api_active)" "<b>$api_active</b> active assets" "$WORK/report.html"
    if grep -q -- "$REPORT_TOKEN" "$WORK/report.html"; then fail "token rendered by the PHP client"; else pass "token not rendered"; fi
    check "CSV download" 200 "$(curl -s -D "$WORK/csv.headers" -o "$WORK/wo.csv" -w '%{http_code}' "$P/work-orders.csv")"
    contains "CSV served as an attachment" "attachment; filename=" "$WORK/csv.headers"
    contains "CSV has the AssetOps header row" "Work order" "$WORK/wo.csv"
    check "client has no write routes" 405 "$(curl -s -o /dev/null -w '%{http_code}' -X POST "$P/")"

    # Revocation applies at once, and only to that token.
    curl -s -b "$JAR" "$BASE/api-tokens" -o "$WORK/tokens.html"
    id="$(grep -oE 'api-tokens/[0-9]+/revoke' "$WORK/tokens.html" | head -1 | grep -oE '[0-9]+')"  # newest first
    curl -s -o /dev/null -b "$JAR" -c "$JAR" --data-urlencode "_csrf=$(csrf_from "$WORK/tokens.html")" "$BASE/api-tokens/$id/revoke"
    check "after revoking its token the client reports 502" 502 "$(curl -s -o "$WORK/after.html" -w '%{http_code}' "$P/")"
    contains "with an explanation" "AssetOps refused the API token" "$WORK/after.html"
    check "the import token still works" 0 "$(import "$IMPORT_TOKEN" "$CSV")"
fi

echo
if [ "$FAILED" -eq 0 ]; then echo "All integration checks passed."; else echo "$FAILED integration check(s) FAILED."; fi
exit $(( FAILED > 0 ))
