#!/usr/bin/env bash
# Post-deployment smoke test for AssetOps: checks a running instance end to end over HTTP.
#
#   DEMO_USER_PASSWORD=... scripts/smoke-test.sh http://localhost:8080            # Docker Compose
#   DEMO_USER_PASSWORD=... scripts/smoke-test.sh http://localhost:8080/assetops   # external Tomcat
#
# Needs the demo profile (fictional accounts admin@, supervisor@, tech1@assetops.test) and curl.
# It creates one asset named SMOKE-<timestamp>; run it against demo or test instances only.
# Exit code 0 only if every check passes.
set -uo pipefail

BASE="${1:?usage: smoke-test.sh BASE_URL (including any context path)}"
BASE="${BASE%/}"
PW="${DEMO_USER_PASSWORD:?set DEMO_USER_PASSWORD}"
CTX="/$(printf '%s' "$BASE" | sed -E 's#^https?://[^/]+/?##')"   # context path, "/" for root
CTX="${CTX%/}"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
FAILED=0

pass() { printf 'PASS  %s\n' "$1"; }
fail() { printf 'FAIL  %s\n' "$1"; FAILED=$((FAILED + 1)); }
check() { # check "description" expected actual
    if [ "$2" = "$3" ]; then pass "$1"; else fail "$1 (expected $2, got $3)"; fi
}
code() { curl -s -o /dev/null -w '%{http_code}' "$@"; }

csrf_from() { # extracts the CSRF token from an HTML page
    grep -o 'name="_csrf" value="[^"]*"' "$1" | head -1 | sed 's/.*value="//; s/"$//'
}

login() { # login <user> -> cookie jar $WORK/<user>
    local jar="$WORK/$1"
    curl -s -c "$jar" "$BASE/login" -o "$WORK/login.html"
    local token; token="$(csrf_from "$WORK/login.html")"
    curl -s -o /dev/null -D "$WORK/$1.headers" -b "$jar" -c "$jar" \
        --data-urlencode "username=$1@assetops.test" --data-urlencode "password=$PW" \
        --data-urlencode "_csrf=$token" "$BASE/login"
    grep -i '^location:' "$WORK/$1.headers" | tr -d '\r' | sed 's/^[Ll]ocation: *//'
}

echo "Smoke test against $BASE (context path '${CTX:-/}')"

# --- anonymous ------------------------------------------------------------------------------
check "health endpoint is UP" '"status":"UP"' "$(curl -s "$BASE/actuator/health" | grep -o '"status":"UP"' | head -1)"
check "anonymous API call -> 401" 401 "$(code "$BASE/api/v1/me")"
loc="$(curl -s -o /dev/null -w '%{redirect_url}' "$BASE/")"
case "$loc" in *"$CTX/login") pass "anonymous page -> redirect to $CTX/login";; *) fail "anonymous redirect went to '$loc'";; esac
check "stylesheet served" 200 "$(code "$BASE/css/app.css")"
check "POST without CSRF token -> 403" 403 "$(code -X POST "$BASE/login" -d 'username=x&password=y')"

# --- sign-in -----------------------------------------------------------------------------------
for u in admin supervisor tech1; do
    loc="$(login "$u")"
    case "$loc" in *"$CTX/"|*"$CTX/?continue") pass "sign-in as $u";; *) fail "sign-in as $u redirected to '$loc'";; esac
done
cookie="$(grep -i '^set-cookie: JSESSIONID' "$WORK/admin.headers" | tr -d '\r')"
for attr in HttpOnly "SameSite=Lax" "Path=${CTX:-/}"; do
    case "$cookie" in *"$attr"*) pass "session cookie has $attr";; *) fail "session cookie lacks $attr: $cookie";; esac
done
tok="$(curl -s -c "$WORK/x" "$BASE/login" -o "$WORK/l.html"; csrf_from "$WORK/l.html")"
loc="$(curl -s -o /dev/null -w '%{redirect_url}' -b "$WORK/x" -c "$WORK/x" \
    --data-urlencode "username=nobody@assetops.test" --data-urlencode "password=wrong-password" \
    --data-urlencode "_csrf=$tok" "$BASE/login")"
case "$loc" in *"/login?error") pass "wrong password is refused";; *) fail "wrong password redirected to '$loc'";; esac

# --- pages: render, and every link carries the context path --------------------------------
for page in / /assets /work-orders /maintenance-plans /inspections /reports /sites; do
    status="$(curl -s -b "$WORK/supervisor" -o "$WORK/page.html" -w '%{http_code}' "$BASE$page")"
    check "supervisor GET $page" 200 "$status"
    if [ -n "$CTX" ]; then
        bad="$(grep -oE '(href|action|src)="/[^"]*"' "$WORK/page.html" | grep -v "=\"$CTX/" | head -3)"
        if [ -z "$bad" ]; then pass "links on $page include $CTX"; else fail "links on $page miss $CTX: $bad"; fi
    fi
done
check "technician GET /my-work" 200 "$(code -b "$WORK/tech1" "$BASE/my-work")"
check "admin GET /admin/users" 200 "$(code -b "$WORK/admin" "$BASE/admin/users")"
check "admin GET /admin/audit" 200 "$(code -b "$WORK/admin" "$BASE/admin/audit")"

# --- authorization ---------------------------------------------------------------------------
check "technician GET /reports -> 403" 403 "$(code -b "$WORK/tech1" "$BASE/reports")"
check "technician GET /api/v1/reports/summary -> 403" 403 "$(code -b "$WORK/tech1" "$BASE/api/v1/reports/summary")"
check "supervisor GET /admin/audit -> 403" 403 "$(code -b "$WORK/supervisor" "$BASE/admin/audit")"

# --- API and reports -------------------------------------------------------------------------
check "supervisor GET /api/v1/reports/summary" 200 "$(code -b "$WORK/supervisor" "$BASE/api/v1/reports/summary")"
ctype="$(curl -s -b "$WORK/supervisor" -o "$WORK/export.csv" -w '%{content_type}' "$BASE/api/v1/reports/work-orders.csv")"
case "$ctype" in text/csv*) pass "CSV export content type";; *) fail "CSV export content type '$ctype'";; esac
check "CSV starts with UTF-8 BOM" "efbbbf" "$(head -c 3 "$WORK/export.csv" | od -An -tx1 | tr -d ' \n')"
# JasperReports with embedded fonts: proves PDF rendering works on this server or container image.
ctype="$(curl -s -b "$WORK/supervisor" -o "$WORK/export.pdf" -w '%{content_type}' "$BASE/api/v1/reports/work-orders.pdf")"
check "PDF export content type" "application/pdf" "$ctype"
check "PDF export is a PDF document" "%PDF-" "$(head -c 5 "$WORK/export.pdf")"
check "unknown page -> 404" 404 "$(curl -s -b "$WORK/supervisor" -o "$WORK/404.html" -w '%{http_code}' "$BASE/no-such-page")"
if grep -qiE 'exception|at [a-z]+\.[a-z]+\.' "$WORK/404.html"; then fail "error page leaks internals"; else pass "error page shows no internals"; fi

# --- a real mutation, audited ----------------------------------------------------------------
curl -s -b "$WORK/supervisor" -c "$WORK/supervisor" "$BASE/assets/new" -o "$WORK/form.html"
token="$(csrf_from "$WORK/form.html")"
assetCode="SMOKE-$(date +%s)"
body="{\"assetCode\":\"$assetCode\",\"name\":\"Smoke test valve\",\"siteId\":1,\"category\":\"VALVE\",\"criticality\":\"LOW\"}"
status="$(curl -s -D "$WORK/create.headers" -o "$WORK/create.json" -w '%{http_code}' -b "$WORK/supervisor" \
    -H "X-CSRF-TOKEN: $token" -H 'Content-Type: application/json' -d "$body" "$BASE/api/v1/assets")"
check "supervisor creates asset via API" 201 "$status"
location="$(grep -i '^location:' "$WORK/create.headers" | tr -d '\r' | sed 's/^[Ll]ocation: *//')"
case "$location" in *"$CTX/api/v1/assets/"*) pass "Location header includes context path";; *) fail "Location header '$location'";; esac
check "duplicate asset -> 409" 409 "$(code -b "$WORK/supervisor" -H "X-CSRF-TOKEN: $token" \
    -H 'Content-Type: application/json' -d "$body" "$BASE/api/v1/assets")"
assetId="$(grep -o '"id":[0-9]*' "$WORK/create.json" | head -1 | cut -d: -f2)"
audit="$(curl -s -b "$WORK/admin" "$BASE/api/v1/audit-events?entityType=ASSET&entityId=${assetId:-0}")"
case "$audit" in *'"totalElements":1'*'ASSET_CREATED'*|*'ASSET_CREATED'*'"totalElements":1'*) pass "asset creation audited once";;
    *) fail "audit for asset ${assetId:-?}: $audit";; esac

# --- sign-out --------------------------------------------------------------------------------
curl -s -b "$WORK/tech1" -c "$WORK/tech1" "$BASE/my-work" -o "$WORK/mw.html"
token="$(csrf_from "$WORK/mw.html")"
loc="$(curl -s -o /dev/null -w '%{redirect_url}' -b "$WORK/tech1" -c "$WORK/tech1" -d "_csrf=$token" "$BASE/logout")"
case "$loc" in *"/login?logout") pass "sign-out";; *) fail "sign-out redirected to '$loc'";; esac
check "session ended after sign-out" 401 "$(code -b "$WORK/tech1" "$BASE/api/v1/me")"

echo
if [ "$FAILED" -eq 0 ]; then echo "All checks passed."; else echo "$FAILED check(s) failed."; fi
exit "$FAILED"
