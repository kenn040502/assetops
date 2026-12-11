# AssetOps reporting client (PHP / Laravel)

A small Laravel 13 application that shows the AssetOps maintenance dashboard figures and downloads
the work order CSV. Everything comes from the AssetOps REST API. It has **no database of its own**
and only ever sends GET requests.

## Setup

Requirements: PHP 8.3+ and Composer.

```bash
composer install
cp .env.example .env
php artisan key:generate
```

In AssetOps, sign in as an admin or supervisor, open **API tokens** and create a token with the
scopes **`reports:read`** and **`assets:read`** (the second fills the site filter). Then set the
following in `.env`, or as environment variables, which take precedence:

```dotenv
ASSETOPS_BASE_URL=http://localhost:8080      # include a context path if there is one
ASSETOPS_API_TOKEN=aop_...
```

```bash
php artisan serve --port=8099                # http://127.0.0.1:8099, this machine only
```

The figures are manager-level information, and this client has no login of its own. If anyone
besides you can reach it, set `REPORTING_BASIC_AUTH_USER` and `REPORTING_BASIC_AUTH_PASSWORD`
(serve it over HTTPS as well).

## Pages

| Path | What it does |
|---|---|
| `/` | Dashboard figures, filtered by site and date range (`?site=&from=&to=`) |
| `/work-orders.csv` | The work order export, filtered by status, site, period and date field |

## Failure handling

| Situation | What the user sees | Status |
|---|---|---|
| Bad filter (not a date, `to` before `from`, unknown status) | The field error. The API is not called. | 422 |
| AssetOps rejects the request (400) | Its problem detail, field by field | 422 |
| Token wrong, expired or revoked, or owner disabled (401) | What to fix. The token is never shown. | 502 |
| Token lacks a scope, or owner is not a manager (403) | Which scopes are needed | 502 |
| AssetOps unreachable, or 502/503/504 | "Try again shortly", after 2 retries | 503 |
| No token configured | Configuration message | 500 |

A 4xx answer is never retried. Request timeouts default to 10 seconds (`ASSETOPS_TIMEOUT`).

## Tests

```bash
php artisan test
```

The feature tests fake the API with `Http::fake` and check:
- the token is sent as a bearer header and never rendered;
- filters reach the API, and invalid filters never do;
- only GET requests are made;
- each failure mode above;
- the CSV is passed through as a download;
- basic auth is enforced when configured.
