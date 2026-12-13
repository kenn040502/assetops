# AssetOps: Enterprise Asset & Maintenance Management

[![CI](https://github.com/kenn040502/assetops/actions/workflows/ci.yml/badge.svg)](https://github.com/kenn040502/assetops/actions/workflows/ci.yml)

AssetOps helps an industrial maintenance team track equipment, schedule preventive maintenance,
assign work orders and monitor overdue inspections. It is an independent portfolio project built
with **Java 21, Spring Boot 3.5, Thymeleaf, MySQL 8.4, Flyway and Spring Security**, and it deploys
as a WAR to Apache Tomcat 10.1.

> All data is synthetic and every site, asset and person is fictional. This is not an SLB product
> and makes no claim of knowledge of any company's internal systems.

| | |
|---|---|
| ![Supervisor dashboard](docs/screenshots/01-dashboard-supervisor.png) | ![Work order with history](docs/screenshots/05-work-order-verified.png) |
| ![Audit log](docs/screenshots/07-audit-trail.png) | ![OpenAPI documentation](docs/screenshots/08-api-docs.png) |

## Contents

- [Features](#features)
- [Technology](#technology)
- [Project layout](#project-layout)
- [Quick start (Docker)](#quick-start-docker)
- [Build and test](#build-and-test)
- [Running outside Docker](#running-outside-docker)
- [Configuration](#configuration)
- [API](#api)
- [Continuous integration](#continuous-integration)
- [Known limitations](#known-limitations)
- [Documentation](#documentation)

## Features

- **Asset register:** sites and assets with search, filters, pagination, optimistic locking and
  retirement (assets are retired, never deleted).
- **Work orders:** the lifecycle `OPEN → ASSIGNED → IN_PROGRESS → COMPLETED → VERIFIED`, plus
  reassign, cancel and reopen. Every step is kept in a history timeline. Technicians see only their
  own work, and overdue is computed from the business date.
- **Preventive maintenance:** maintenance plans generate work orders manually or by a nightly job.
  Generation is idempotent and safe under concurrency, with a capped catch-up of missed occurrences.
- **Inspections:** PASS, FAIL or NOT_APPLICABLE. A failed inspection can raise exactly one
  corrective work order.
- **Dashboard and reports:** figures filtered by site and period, where each tile links to the list
  it counts. A D3.js trend chart is drawn from a server-rendered table, as progressive enhancement.
  The work order report exports to CSV (with formula-injection protection) and to PDF
  (JasperReports).
- **Security:** session login with BCrypt and CSRF, three roles (administrator, supervisor,
  technician) enforced at URL, service and object level, a strict Content-Security-Policy, and
  scoped, revocable personal API tokens for other applications.
- **Audit log:** every successful change and every sign-in, written in the same transaction as the
  change. It is read-only and holds no credentials.
- **Integrations:** a [Python CSV import client](integrations/python-import/README.md) and a
  [Laravel (PHP) reporting client](integrations/php-reporting/README.md), both using API tokens.

## Technology

| Area | Choice |
|---|---|
| Language and framework | Java 21, Spring Boot 3.5.16 (Spring MVC, Data JPA, Security, Validation, Actuator) |
| User interface | Thymeleaf, server-rendered, works without JavaScript; D3.js 7.9.0 for the trend chart |
| Database | MySQL 8.4, schema owned by Flyway (migrations `V1` to `V6`) |
| Reports | CSV, and PDF with JasperReports 7.1.1 (templates compiled at build time) |
| API | REST under `/api/v1`, RFC 9457 errors, OpenAPI documentation with springdoc |
| Deployment | Docker Compose, executable WAR, or external Apache Tomcat 10.1 with a JNDI datasource |
| Tests | JUnit 5, MockMvc, Testcontainers (real MySQL), Playwright browser test, JaCoCo coverage |
| Integrations | Python 3.10+ (standard library only), PHP 8.3+ with Laravel 13 |

## Project layout

```
assetops/
├── src/main/java/com/portfolio/assetops/   application code, one package per business domain
│   ├── asset/  workorder/  maintenance/  inspection/
│   ├── reporting/  audit/  apitoken/  user/  security/
│   └── common/  config/
├── src/main/resources/
│   ├── db/migration/        Flyway migrations V1 to V6
│   ├── templates/           Thymeleaf pages
│   └── static/              CSS, JavaScript and the vendored D3.js
├── src/main/jasperreports/  PDF report template (.jrxml)
├── src/build/java/          build-time compiler for the report template
├── src/test/java/           unit tests (*Test), integration tests (*IT), browser test (e2e/)
├── integrations/            Python import client and Laravel reporting client
├── scripts/                 smoke test, Tomcat deployment check, integration check
├── deploy/tomcat/           Tomcat context template for the JNDI datasource
├── docs/                    architecture, deployment, demo, specification, development log
├── compose.yaml, Dockerfile Docker Compose stack (app and MySQL)
└── .github/workflows/ci.yml GitHub Actions pipeline
```

## Quick start (Docker)

Requirements: Docker with Compose v2.

```bash
cp .env.example .env          # local placeholder credentials; edit before any shared use
docker compose up --build
```

Open <http://localhost:8080>. With the default `demo` profile these fictional accounts exist, all
using the `DEMO_USER_PASSWORD` value from your `.env`:

| Email | Role |
|---|---|
| `admin@assetops.test` | Administrator |
| `supervisor@assetops.test` | Supervisor |
| `tech1@assetops.test` | Technician |
| `tech2@assetops.test` | Technician |

MySQL is reachable only on the private compose network; the app port is bound to `127.0.0.1`.
Data persists in the `db-data` volume (`docker compose down -v` deletes it).

## Build and test

Requirements: JDK 21 and a running Docker daemon (integration tests start `mysql:8.4` with
Testcontainers). Maven itself is downloaded by the wrapper. The first `verify` also downloads headless
Chromium (about 150 MB, once) for the browser test; on a minimal Linux host, install its system libraries
with `npx playwright install-deps chromium`.

```bash
./mvnw clean verify          # unit (*Test) + integration (*IT) + browser end-to-end test; coverage report
./mvnw test                  # unit tests only, no Docker needed
```

Results: `target/surefire-reports`, `target/failsafe-reports`, coverage in `target/site/jacoco/index.html`,
browser-test video and screenshots in `target/e2e/`. To record the captioned demo, see [docs/demo.md](docs/demo.md).

Report templates (`src/main/jasperreports/*.jrxml`) are compiled by Maven in `process-classes`. When you
start the application from an IDE, run `./mvnw process-classes` once first, and again after changing a
template; the application refuses to start without `reports/work-orders.jasper` (ADR-41).

### Setup from a clean checkout
1. Install Git, Docker (with Compose v2) and, for building and testing, JDK 21.
2. `git clone <repository> && cd assetops`
3. `cp .env.example .env` and replace the placeholder passwords. They work as-is on loopback only.
4. `docker compose up --build`, then open <http://localhost:8080> and sign in with a demo account (table above).
5. Optional: `./mvnw clean verify` to run every test,
   `DEMO_USER_PASSWORD=<value from .env> scripts/smoke-test.sh http://localhost:8080` to check the running stack.

On Windows use `mvnw.cmd` instead of `./mvnw`.

## Running outside Docker

```bash
./mvnw clean package -DskipTests
DB_URL='jdbc:mysql://localhost:3306/assetops?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true' \
DB_USERNAME=assetops DB_PASSWORD=... \
SPRING_PROFILES_ACTIVE=demo DEMO_USER_PASSWORD=... \
java -jar target/assetops.war
```

The database must exist and be empty or previously migrated by Flyway. The WAR carries its MySQL
driver for this mode (in `WEB-INF/lib-provided`). For an **external Tomcat 10.1** (JNDI datasource,
driver in Tomcat's `lib`), follow [docs/deployment.md](docs/deployment.md#external-tomcat-101).

## Configuration

Secrets come only from the environment; nothing sensitive is committed. In Docker Compose they are
read from `.env` (see [.env.example](.env.example)).

| Variable | Purpose | Default |
|---|---|---|
| `DB_URL` | JDBC URL | `jdbc:mysql://localhost:3306/assetops?...` |
| `DB_USERNAME` / `DB_PASSWORD` | Database credentials | `assetops` / empty |
| `SPRING_PROFILES_ACTIVE` | `demo` seeds fictional accounts | none |
| `DEMO_USER_PASSWORD` | Password for demo accounts (≥ 12 chars) | required with `demo` |
| `APP_PORT` | Host port of the app in Docker Compose (bound to `127.0.0.1`) | `8080` |
| `MYSQL_ROOT_PASSWORD` | MySQL root password in Docker Compose | none, set in `.env` |
| `SESSION_COOKIE_SECURE` | Mark session cookie `Secure` (set `true` behind HTTPS) | `false` |
| `assetops.business-timezone` | Zone for business dates such as "overdue" | `Asia/Kuching` |
| `MAINTENANCE_SCHEDULER_ENABLED` | Run the nightly preventive generation job in this instance | `true` |
| `assetops.maintenance.horizon-days` / `max-occurrences-per-run` / `cron` | Generation horizon, catch-up limit, schedule | `7` / `12` / `0 15 0 * * *` |

## API

Base path `/api/v1`, JSON. Errors use RFC 9457 `application/problem+json`. Interactive documentation
(signed in): `/swagger-ui.html`. There are two ways to authenticate:

- **Browser session:** sign in first. Mutating requests carry the CSRF token in `X-CSRF-TOKEN`.
- **API token** for scripts and other applications: an admin or supervisor creates one under
  **API tokens** and sends it as `Authorization: Bearer aop_…`. No CSRF token is needed. A token acts
  as its owner but only within its scopes, and every endpoint not listed below refuses tokens.

| Scope | Endpoints |
|---|---|
| any token | `GET /api/v1/me` |
| `reports:read` | `GET /api/v1/reports/summary`, `GET /api/v1/reports/trend`, `GET /api/v1/reports/work-orders.csv`, `GET /api/v1/reports/work-orders.pdf` (owner must be admin or supervisor) |
| `assets:read` | `GET /api/v1/sites`, `GET /api/v1/assets`, `GET /api/v1/assets/{id}` |
| `assets:write` | `POST /api/v1/assets` (owner must be admin or supervisor) |

The clients in [integrations/](integrations/) use these tokens: a
[Python CSV import tool](integrations/python-import/README.md) and a
[Laravel reporting client](integrations/php-reporting/README.md).

| Method | Endpoint | Who | Notes |
|---|---|---|---|
| GET | `/api/v1/me` | any signed-in user | caller identity |
| GET | `/api/v1/sites` | any signed-in user | all sites (`id`, `code`, `name`) |
| GET | `/api/v1/assets` | any signed-in user | `q`, `siteId`, `category`, `criticality`, `status`, `page`, `size` (≤ 100), `sort` (`assetCode`, `name`, `status`, `commissionedOn`, `updatedAt` + `,asc`/`,desc`) |
| POST | `/api/v1/assets` | admin, supervisor | 201 + `Location`; 409 on duplicate code |
| GET | `/api/v1/assets/{id}` | any signed-in user | 404 if missing |
| PATCH | `/api/v1/assets/{id}` | admin, supervisor | partial update; `version` required; `{"status":"RETIRED"}` retires |
| GET | `/api/v1/work-orders` | any signed-in user | `status`, `active`, `assetId`, `siteId`, `assigneeId`, `type`, `priority`, `overdue`, `page`, `size`, `sort` (`dueDate`, `createdAt`, `updatedAt`, `status`); technicians always see only their own |
| POST | `/api/v1/work-orders` | admin, supervisor | 201 + `Location`; optional `assigneeId` assigns immediately |
| GET | `/api/v1/work-orders/{id}` | managers; assigned technician | includes `history`; 404 for other technicians |
| POST | `/api/v1/work-orders/{id}/assign` | admin, supervisor | `{"assigneeId":3,"version":0}` (also reassigns) |
| POST | `/api/v1/work-orders/{id}/start` | assigned technician | `{"version":1}` |
| POST | `/api/v1/work-orders/{id}/complete` | assigned technician | `{"completionNotes":"…","version":2}` |
| POST | `/api/v1/work-orders/{id}/verify` | admin, supervisor | `{"version":3}` |
| POST | `/api/v1/work-orders/{id}/cancel` | admin, supervisor | `{"reason":"…","version":n}`; open or assigned only |
| POST | `/api/v1/work-orders/{id}/reopen` | admin, supervisor | `{"reason":"…","version":n}`; completed only |
| GET | `/api/v1/maintenance-plans` | any signed-in user | `assetId`, `siteId`, `active`, `dueBefore`, `page`, `size`, `sort` (`nextDueDate`, `title`, `intervalDays`, `updatedAt`) |
| POST | `/api/v1/maintenance-plans` | admin, supervisor | `{"assetId":1,"title":"…","intervalDays":30,"nextDueDate":"2027-01-15","priority":"MEDIUM"}` |
| GET | `/api/v1/maintenance-plans/{id}` | any signed-in user | |
| PATCH | `/api/v1/maintenance-plans/{id}` | admin, supervisor | partial update incl. `active`; `version` required |
| POST | `/api/v1/maintenance-plans/{id}/generate` | admin, supervisor | generates due occurrences; returns `occurrences`, `nextDueDate`, `limitReached`; 409 if inactive |
| GET | `/api/v1/inspections` | any signed-in user | `assetId`, `siteId`, `outcome`, `awaitingCorrection`, `from`, `to` (business dates) |
| POST | `/api/v1/inspections` | any signed-in user | `{"assetId":1,"outcome":"FAIL","notes":"…","inspectedAt":"2026-12-10T09:30"}` (local time, optional) |
| GET | `/api/v1/inspections/{id}` | any signed-in user | |
| POST | `/api/v1/inspections/{id}/corrective-order` | admin, supervisor | `{"dueDate":"…","priority":"HIGH","assigneeId":3,"version":0}` → 201 work order; 409 if not FAIL or already corrected |
| GET | `/api/v1/reports/summary` | admin, supervisor | dashboard figures; `siteId`, `from`, `to` (business dates, default last 30 days) |
| GET | `/api/v1/reports/trend` | admin, supervisor | orders created and completed per business date (zero-filled); same parameters as the summary, at most 366 days |
| GET | `/api/v1/reports/work-orders.pdf` | admin, supervisor | the same filters as the CSV, as a printable A4 PDF (JasperReports); at most 2,000 rows, otherwise 400 |
| GET | `/api/v1/reports/work-orders.csv` | admin, supervisor | `status`, `siteId`, `from`, `to`, `dateField` (`DUE` default, `CREATED`, `COMPLETED`); CSV attachment, ≤ 50,000 rows |
| GET | `/api/v1/audit-events` | admin | `action`, `entityType`, `entityId`, `actorId`, `from`, `to`, `page`, `size`; newest first; read-only |

Example (from a signed-in browser session, CSRF token in `X-CSRF-TOKEN`):

```http
POST /api/v1/assets
{"assetCode":"RSP-C-150","name":"Booster compressor","siteId":2,"category":"COMPRESSOR","criticality":"MEDIUM"}
→ 201 Created, Location: /api/v1/assets/15

PATCH /api/v1/assets/15
{"criticality":"HIGH","version":0}
→ 200 OK (version 1); repeating with "version":0 → 409 Version conflict
```

## Continuous integration

[GitHub Actions](.github/workflows/ci.yml) runs four jobs on every push to `main` and on every pull request:

1. **Build and test:** `./mvnw verify` with unit tests, integration tests on MySQL 8.4 (Testcontainers)
   and the browser test; it uploads test reports, recordings and the coverage report.
2. **Integration clients:** the Python and PHP client test suites on their minimum versions
   (Python 3.10, PHP 8.3).
3. **External Tomcat 10.1:** the WAR deployed to the official Tomcat image with a JNDI datasource,
   then smoke-tested.
4. **Container image and Compose:** the image build, then the quick start above, the smoke test and
   the integration check against the running stack.

The Java suite has 226 tests (85 unit, 141 integration) and covers about 93 % of lines.

## Known limitations

- Session revocation uses an in-memory registry: correct for one instance; clustering would need a
  shared session store.
- Dashboard figures are computed on each request (indexed SQL counts, no cache); fine at this scale.
- The audit log has no retention or archiving policy yet, and no tamper evidence beyond the application
  offering no edit path (a database administrator can still change rows).
- CSV export is capped at 50,000 rows per file; larger extracts need narrower filters. A PDF holds at most
  2,000 rows, because it is built in memory.
- Retiring an asset does not deactivate its plans automatically; such plans simply stop generating (409 on manual generate).
- Work orders have no attachments or parts/labour tracking; the history is shown in full on the detail page.
- Asset text search uses `LIKE '%…%'`, which cannot use an index: fine for thousands of assets, but a
  much larger register would need a full-text index.
- PATCH cannot clear `commissionedOn` (null means "unchanged"); asset codes cannot be renamed by design.
- Not production-ready: no TLS termination, backup automation, monitoring, load or penetration testing;
  see [docs/deployment.md](docs/deployment.md#production-limitations).
- The browser test covers the main workflow only; the other pages are covered by MockMvc integration tests
  and the HTTP smoke test. The demo recording is automated and captioned, with no voice-over.
- API tokens have no rate limiting and no IP allow-list. Failed token attempts are not audited, because
  they could flood the log; a gateway or WAF would add these in production.
- API tokens cannot be renewed: create a new token and revoke the old one.
- The PHP reporting client has no login of its own; it relies on optional basic auth and its network
  placement.
- The Python import only creates assets. Updates and retirement stay deliberate browser actions.
- MSSQL and MongoDB are not used (see
  [architecture.md](docs/architecture.md#technologies-deliberately-not-used)).

## Documentation

| Document | Contents |
|---|---|
| [docs/architecture.md](docs/architecture.md) | Structure, data model and the decision log (ADR-01 to ADR-41) |
| [docs/deployment.md](docs/deployment.md) | Docker, executable WAR, external Tomcat 10.1, backup and restore, operations, production limitations |
| [docs/demo.md](docs/demo.md) | Presenter script for a live demo, and the trade-offs worth explaining |
| [docs/demo/assetops-demo.webm](docs/demo/assetops-demo.webm) | Captioned demo recording, under two minutes |
| [docs/development-log.md](docs/development-log.md) | The nine build phases, with each phase's checklist and gate evidence |
| [docs/specification.md](docs/specification.md) | The product specification the project was built from |
| [docs/vendored-libraries.md](docs/vendored-libraries.md) | How the self-hosted D3.js is pinned, verified and upgraded |
