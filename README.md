# AssetOps — Enterprise Asset & Maintenance Management

AssetOps helps an industrial maintenance team track equipment, schedule preventive maintenance,
assign work orders and monitor overdue inspections. It is an independent portfolio project built
with **Java 21, Spring Boot 3.5, Thymeleaf, MySQL 8.4, Flyway and Spring Security**, deployable as
a WAR to Apache Tomcat 10.1.

> All data is synthetic and every site, asset and person is fictional. This is not an SLB product
> and makes no claim of knowledge of any company's internal systems.

| | |
|---|---|
| ![Supervisor dashboard](docs/screenshots/01-dashboard-supervisor.png) | ![Work order with history](docs/screenshots/05-work-order-verified.png) |
| ![Audit log](docs/screenshots/07-audit-trail.png) | ![OpenAPI documentation](docs/screenshots/08-api-docs.png) |

- **Demo recording** (captioned, under two minutes): [docs/demo/assetops-demo.webm](docs/demo/assetops-demo.webm);
  presenter script and trade-offs: [docs/demo.md](docs/demo.md)
- Architecture and decision log (ADR-01 to ADR-35): [docs/architecture.md](docs/architecture.md)
- Deployment (Docker, executable WAR, external Tomcat 10.1), backup/restore, operations: [docs/deployment.md](docs/deployment.md)
- Product specification: [docs/specification.md](docs/specification.md)

## Progress

| Phase | Scope | Status |
|---|---|---|
| 1 | Maven skeleton, MySQL, Flyway, Docker, security | **Done** — gate verified (see below) |
| 2 | Asset CRUD and search | **Done** — gate verified (see below) |
| 3 | Work orders and assignment | **Done** — gate verified (see below) |
| 4 | Maintenance plans and inspections | **Done** — gate verified (see below) |
| 5 | Dashboard, reports and audit | **Done** — gate verified (see below) |
| 6 | Testing, deployment (external Tomcat) and documentation | **Done** — gate verified (see below) |
| 7 | Optional PHP / Python integrations | **Done**: gate verified (see below) |
| 8 | Dashboard trend chart (D3.js, progressive enhancement) | **Done**: gate verified (see below) |
| 9 | PDF report export (JasperReports) | **Done**: gate verified (see below) |

### Phase 1 checklist
- [x] Maven project with pinned wrapper (Maven 3.9.16), Spring Boot 3.5.16, Java 21, WAR packaging
- [x] Flyway migration `V1__create_users.sql` (unique email, role CHECK, optimistic-lock version);
      Flyway pinned to 11.20.3 because Boot's managed 11.7.2 only supports MySQL ≤ 8.1
- [x] Session login/logout, BCrypt hashes, CSRF on all mutations, disabled-account enforcement
- [x] Role-specific navigation; server-side authorization at URL **and** service level
- [x] Admin user management (create, edit role/enabled, reset password, stale-edit protection)
- [x] Disabling a user or changing their role expires their live sessions immediately
- [x] RFC 9457 problem responses for the API (401/403/400/404/409), safe HTML error page
- [x] Health endpoints (details only for admins), CSP and security headers, structured (ECS) logs in Docker
- [x] Demo accounts seeded only under the `demo` profile, password from the environment
- [x] Docker Compose (app + MySQL, health checks, persistent volume, MySQL not published)
- [x] GitHub Actions workflow running `./mvnw verify`
- [x] 41 automated tests passing (13 unit, 28 integration on MySQL 8.4 via Testcontainers)

**Phase 1 gate evidence (2026-12-10, Windows 11, Docker Desktop 29.9, JDK 21.0.13):**
`./mvnw clean verify` → BUILD SUCCESS, 41 tests, 0 failures. From an export of the staged tree
(`git checkout-index`) with `cp .env.example .env && docker compose up --build`: both containers
healthy, Flyway applied V1 to an empty schema, the admin, supervisor and technician demo accounts
signed in through the real login form with CSRF, the technician and supervisor got 403 on `/admin/users`,
anonymous API calls got a 401 problem response, and a POST without a CSRF token got 403. After an
app restart the schema was up to date, the seed created 0 new accounts and logins still worked.
MySQL had no host port mapping. GitHub Actions run #1 (ubuntu-24.04) passed both jobs:
`./mvnw verify` with Testcontainers, and the Docker image build plus compose validation.

### Phase 2 checklist
- [x] Migration `V2__create_sites_and_assets.sql`: FK to sites, unique asset code (case-insensitive
      collation), CHECK constraints on enums, indexes on site/status and status
- [x] Asset create, view, edit, search; filters by text, site, category, criticality and status
- [x] Assets are retired, never deleted; retirement needs a confirmation page and is terminal
- [x] Asset codes stored in canonical upper case and immutable; duplicates → 409 (API) or field error (web),
      including concurrent creates, which the unique key resolves to exactly one row
- [x] Commissioning date cannot be in the future, judged by the Asia/Kuching business date
- [x] Optimistic locking: edits carry the version the user saw; stale edits → 409
- [x] Technicians can read but not create, edit or retire, enforced at URL and service level
- [x] REST `GET/POST /api/v1/assets`, `GET/PATCH /api/v1/assets/{id}` with pagination (default 20,
      max 100), allowlisted sorting, RFC 9457 errors; LIKE wildcards in search text are escaped
- [x] Web pages: filterable, paginated list with bookmarkable GET filters; detail; create/edit forms; retire
      confirmation; site list and creation for managers; no JavaScript required
- [x] Demo profile adds 3 fictional sites and 13 assets (pumps, compressors, generators, sensors…)
- [x] 83 automated tests passing (27 unit, 56 integration)

**Phase 2 gate evidence (2026-12-10):** `./mvnw clean verify` → BUILD SUCCESS, 83 tests, 0 failures.
I started the Phase 1 commit with Compose, then the staged Phase 2 tree on the **same** database
volume. Flyway reported the schema at version 1, applied only V2, and kept the existing users.
Against the running app:
- the technician listed active pumps through the API;
- the supervisor created an asset through the web form (302 to its detail page) and another through
  the API (201, version 0);
- a duplicate code typed in lower case was rejected with a field error;
- the technician got 403 for both an API create and the web create form;
- the new rows were present in MySQL and the rejected one was absent.

### Phase 3 checklist
- [x] Migration `V3__create_work_orders.sql`: work orders with FKs to assets and users, CHECK constraints
      that make inconsistent rows impossible (e.g. a verified order without a verifier, a cancelled order
      without a reason), indexes for status/due date and assignee/status; append-only `work_order_events`
- [x] Lifecycle `OPEN → ASSIGNED → IN_PROGRESS → COMPLETED → VERIFIED`, plus reassign, cancel (before work
      starts, reason required) and reopen (completed → assigned, reason required, previous notes kept in history)
- [x] Invalid transitions → 409; missing completion notes or reasons → 400; stale version → 409
- [x] Only managers create, assign, verify, cancel and reopen; only the assigned technician starts and completes
- [x] A technician asking for another technician's order gets **404**, the same as a missing one; their
      list and search are always restricted to their own work
- [x] Assignee must be an enabled technician; retired assets cannot get new work orders; due dates cannot be in the past
- [x] Overdue derived from the Asia/Kuching business date (never stored); closed work is never overdue
- [x] Full history timeline per order (who, what, when, from/to status, note)
- [x] Web: work-order list with filters, "My work" queue for technicians, create form (also from an asset
      page), detail page offering only the actions the viewer may take, reason page for cancel/reopen
- [x] Demo profile adds 6 work orders in every state, some overdue
- [x] 119 automated tests passing (39 unit, 80 integration)

**Phase 3 gate evidence (2026-12-10):** `./mvnw clean verify` → BUILD SUCCESS, 119 tests, 0 failures.
The concurrency test (four simultaneous verifications of one order) first failed with MySQL deadlocks
returning 500: see ADR-20 for the cause and the fix. After the fix, exactly one verification succeeds,
the other three get 409, and the history holds one VERIFIED event.
I started the Phase 2 commit with Compose, then the Phase 3 tree on the **same** volume. Flyway applied
only V3, the 13 existing assets were kept, and the demo seed added the work orders. Against the running app:
- the supervisor created a work order (201) and assigned it to tech1;
- tech1 got 403 creating one;
- tech2 got 404 both reading and starting tech1's order;
- completing before starting got 409 ("Cannot complete a work order that is assigned");
- the supervisor got 403 starting it;
- tech1 started it;
- completing without notes got 400 (`completionNotes: is required`);
- tech1 completed it;
- verifying with a stale version got 409 "Version conflict";
- the supervisor verified it;
- an anonymous request got 401;
- tech1's list showed only their 3 orders, against 7 for the supervisor.

In MySQL the order was VERIFIED at version 4, with five events (CREATED, ASSIGNED, STARTED, COMPLETED,
VERIFIED) attributed to the right users. GitHub Actions run 48580100791 passed on the Phase 3 commit (`5b902aa`).

### Phase 4 checklist
- [x] Migration `V4__create_maintenance_and_inspections.sql`: plans (interval CHECK 1–3650 days, index on
      active/next due date), `work_orders.plan_id` + `scheduled_for` with the **unique key (plan_id, scheduled_for)**,
      inspections with outcome CHECK, notes required on FAIL, unique `corrective_order_id`
- [x] Maintenance plans: create, view, edit (optimistic locking), deactivate; positive intervals; no past due dates
- [x] Generation of preventive work orders, manually (**Generate**, `POST …/generate`) and by a nightly job
      (00:15 Asia/Kuching): idempotent, safe under concurrency, plan advanced only after a successful insert
- [x] Catch-up: missed occurrences generated oldest first, at most 12 per plan per run (configurable), with
      `limitReached` reported; generation horizon 7 days (configurable)
- [x] Inspections: record PASS / FAIL / NOT_APPLICABLE with observations and inspection time (business-local,
      not in the future); any role records, the inspector is always the caller
- [x] A failed inspection raises a corrective work order through an explicit manager action, at most once
      (repeat or concurrent requests → 409, nothing created)
- [x] Web: plan list/detail/create/edit with Generate button and generated-order history; inspection history with
      filters (site, outcome, date range, "needs action"), record form, detail with corrective-order form;
      links from the asset page
- [x] Demo profile adds 5 plans (some due within the horizon, one inactive) and 6 inspections (2 failures awaiting action)
- [x] 154 automated tests passing (47 unit, 107 integration)

**Phase 4 gate evidence (2026-12-11):** `./mvnw clean verify` → BUILD SUCCESS, 154 tests, 0 failures.
The first full run had one error: AssetApiIT, a Phase 2 test, timed out after 585 s waiting for a connection
to the Testcontainers MySQL (that class took 28 minutes while the machine was idle overnight). A clean rerun
of the whole suite passed in 2 min 35 s with no connection errors and no deadlocks in the log.

The gate tests:
- **Generation:**
  - three API calls and three nightly-job runs at the same time → exactly one order, plan advanced once;
  - repeated generation → nothing new;
  - plan moved back to an already generated date → `created: false`, no duplicate;
  - duplicate `(plan_id, scheduled_for)` inserted directly in SQL → rejected by the unique key;
  - a plan 100 days behind → 12 orders, then 4, then 0.
- **Corrective orders:**
  - five concurrent requests for one failed inspection → one 201, four 409s, one work order;
  - repeat request → 409;
  - invalid input → 400, with the inspection still awaiting correction.

I started the Phase 3 commit with Compose, then the Phase 4 tree on the **same** volume. Flyway applied only V4,
the 13 assets and 6 work orders were kept, and the demo seed added 5 plans and 6 inspections. Against the
running app:
- the supervisor created a plan due today (201);
- tech1 got 403 when generating;
- six concurrent Generate calls all returned 200, and exactly one reported `created: true`. MySQL held one
  order for that plan (`scheduled_for` = today, PREVENTIVE), with the plan advanced 30 days at version 1;
- another Generate call returned no occurrences;
- tech1 recorded a failed inspection (201), and a failure without notes was refused (400);
- tech1 got 403 when raising the corrective order;
- four concurrent supervisor requests produced one 201 and three 409s. The inspection was linked to one order,
  and MySQL held exactly one corrective order for the asset.

All new pages returned 200 for both roles, apart from the expected 403 and 404. The app log had no errors. GitHub Actions run 48597151115 passed on the Phase 4 commit (`84b9ef6`).

### Phase 5 checklist
- [x] Migration `V5__create_audit_events.sql`: `audit_events` (actor, action, entity type/id, UTC time,
      details), indexes by time, by entity and by actor; index on `work_orders.completed_at` for reporting
- [x] Dashboard for managers: active / out-of-service assets, outstanding orders by status, overdue, awaiting
      verification, created and completed in the period, maintenance due within 30 days, failed inspections
      in the period and failures awaiting correction; filter by site and date range (default: last 30 days)
- [x] Every tile links to the list it counts, with the same filter; short lists of overdue orders, upcoming
      plans and failures awaiting action. Technicians get their own figures and queue instead
- [x] Work-order report: filter by status, site and a date range applied to the due, created or completed
      date; 50-row preview with total; CSV export of up to 50,000 rows
- [x] CSV: RFC 4180 quoting, UTF-8 with BOM, business-local times, and **formula injection neutralised**
      (cells starting with `= + - @`, tab or CR are prefixed with `'`)
- [x] Audit log of every successful mutation (users, sites, assets, every work-order transition,
      generated orders, plans, inspections, corrective orders) and of sign-ins, written in the same
      transaction as the change; failed or rejected mutations leave no row
- [x] No credentials in the audit log: password changes record the fact only, credential-like detail keys
      are refused in code, and a failed sign-in never stores the typed user name
- [x] Audit log is read-only (no update or delete path in the code or API) and visible to administrators only,
      on `/admin/audit` and `GET /api/v1/audit-events`, filterable by action, entity, actor and date
- [x] Reports for admins and supervisors only (URL rules and `@PreAuthorize`)
- [x] 189 automated tests passing (69 unit, 120 integration)

**Phase 5 gate evidence (2026-12-11):** `./mvnw clean verify` → BUILD SUCCESS, 189 tests, 0 failures, in 2 min 43 s (final run, after the fixes below).
The gate tests:
- **Metrics agree with fixtures** (`ReportingIT`): on a fresh site, inserted in SQL:
  - 4 assets in 3 states;
  - 7 work orders in every state, with exact created, completed and due dates;
  - 4 plans at the 30-day boundary (+10, +30, +31, inactive);
  - 4 inspections inside and outside the period, one already corrected.

  Every summary figure is asserted exactly, for the default and a 70-day period. Each dashboard figure
  also equals the `totalElements` of the list it links to.
- **Export:**
  - BOM, headers and row count;
  - `=HYPERLINK(…)` exported as `'=HYPERLINK(…)` and `+cmd|calc` as `'+cmd|calc`;
  - commas and quotes escaped;
  - filters by status, due date and completion date;
  - 400 for an unknown status or `to` before `from`, 403 for technicians, 401 anonymous.
- **Audit** (`AuditIT`):
  - user creation and password reset are audited with the admin as actor, and no password or hash
    appears anywhere in the table;
  - a duplicate asset (409) and an invalid transition (409) add no row;
  - the work-order lifecycle records the supervisor for CREATED and VERIFIED, and the technician for
    STARTED and COMPLETED;
  - a job-generated order is audited with no actor;
  - sign-ins are linked to the account, while a typed unknown name is never stored;
  - supervisors get 403 on the log, and POST and DELETE get 405.

I started the Phase 4 commit with Compose, then the Phase 5 tree on the **same** volume. Flyway applied only V5,
and the existing 6 work orders were kept. Against the running app:
- the demo supervisor's summary matched SQL counts taken directly in MySQL: 11 active and 1 out-of-service
  assets, 1 open, 1 assigned, 1 in progress, 2 overdue, 1 awaiting verification, 3 plans due within 30 days,
  2 failures awaiting correction;
- the CSV download had the right headers (`text/csv`, attachment, `no-store`) and started with the BOM;
- tech1 got 403 on `/reports`, and supervisors got 403 on the audit log;
- an asset creation and a work-order cancellation each produced one audit row naming the supervisor;
- the duplicate asset and the repeated cancel (409) produced none;
- the failed sign-in stored "unknown account", not the typed text.

The CSV also exposed a demo-data flaw from Phase 3: the seeded verified order showed completion four
days before its creation date. That seed now stamps every step at seeding time; a fresh stack was checked.
GitHub Actions run 48602877334 passed on the Phase 5 commit (`3b5d233`).

### Phase 6 checklist
- [x] End-to-end browser test (`WorkOrderWorkflowE2EIT`, Playwright + headless Chromium) of the full work-order
      workflow: supervisor creates and assigns, technician starts and completes from "My work", supervisor
      verifies. Each user has a separate browser session, with real CSRF and CSP. Any browser console error
      fails the test. Every run records video and screenshots
- [x] Code coverage measured with JaCoCo (unit + integration, merged): report in `target/site/jacoco/`
- [x] WAR deployed to a **standalone Apache Tomcat 10.1** with a container-managed JNDI datasource, at the
      context path `/assetops`; template in `deploy/tomcat/assetops.xml.example`
- [x] MySQL driver made `provided`, so an external Tomcat loads one driver (removed memory-leak warnings on shutdown)
- [x] `scripts/smoke-test.sh`, a 43-check post-deployment test, used against Compose, executable WAR and Tomcat
- [x] CI: browser test in `verify`; new job deploying to the official `tomcat:10.1` image; the README quick start
      (`docker compose up`) started and smoke-tested in CI; recordings and coverage uploaded as artefacts
- [x] README commands tested from a clean clone; backup and restore performed and verified
- [x] Demo recording and screenshots (`DemoWalkthroughIT`, opt-in), presenter script `docs/demo.md`
- [x] Deployment, backup/restore, operations and production limitations: `docs/deployment.md`; ADR-33 to 35
- [x] 190 automated tests passing (69 unit, 121 integration including the browser test; the opt-in demo
      recorder is skipped in normal runs)

**Phase 6 gate evidence (2026-12-11):**
- **Tests:** `./mvnw clean verify` → BUILD SUCCESS, 190 tests, 0 failures, 3 min 07 s.
  - Coverage: 92.6 % of lines, 77.2 % of branches, 91.5 % of instructions. Measured only; there is no
    minimum, so it cannot be gamed.
  - The 25 % for the root package is the `main` and `configure` entry points, which run only when deployed.
- **External Tomcat:** Apache Tomcat 10.1.63 (download checked against its SHA-512) on Windows 11 with
  JDK 21.0.13, MySQL 8.4 in Docker, WAR at `/assetops`.
  - Flyway migrated an empty schema (V1–V5), and the demo seed ran.
  - No Hikari pool was created, so the app used the JNDI pool.
  - `scripts/smoke-test.sh http://localhost:8080/assetops`: 43/43 passed.
  - A run with a wrong password failed 28 checks with a non-zero exit, so the script does detect failures.
  - Restart: the schema was up to date, nothing was seeded again, 43/43 passed.
  - The JVM ran at UTC+8 (the machine's zone), and timestamps were still stored in UTC.
  - The first shutdown logged JDBC-driver and thread memory-leak warnings. After making the driver
    `provided` and redeploying, the smoke test still passed and the shutdown logged no warnings.
  - The same procedure in the official `tomcat:10.1-jdk21-temurin-noble` image (Tomcat 10.1.62, Linux)
    through `scripts/tomcat-deploy-check.sh`: 43/43.
- **Clean clone:** `git clone` of the Phase 6 work (before the opt-in demo recorder and the OpenAPI title were
  added; the final tree passed the full suite above and in CI), then the README commands as written:
  - `./mvnw clean verify`: BUILD SUCCESS, 190 tests, 3 min 16 s.
  - `cp .env.example .env && docker compose up --build`: healthy in 163 s, smoke test 36/36 (the 7
    context-path checks apply only under a sub-path).
  - `./mvnw clean package -DskipTests` and `java -jar target/assetops.war` with the documented variables
    (database on port 33307): smoke test passed.
  - `./mvnw test`: 69 unit tests passed.

  Run as project `assetops-readme`, so nothing could touch another local stack.
- **Backup and restore**, using the commands in `docs/deployment.md`:
  1. `mysqldump` of the running stack.
  2. `docker compose down -v`, so the volume was gone.
  3. Database alone started, dump restored, application started.
  4. Flyway reported the schema up to date and the seed skipped.
  5. The 14 assets (including the smoke-test asset) and all 5 audit events were back.
- **Browser test:** passed in each run above. Screenshots and video were reviewed by eye.
- **CI:** GitHub Actions run 48613915120 passed on the Phase 6 commit (`0191056`).

### Phase 7 checklist
- [x] Scoped, revocable **personal API tokens**: managers create them under "API tokens" with the
      scopes `reports:read`, `assets:read` and `assets:write`, and an expiry of 365 days at most.
      - Shown once; stored only as a SHA-256 digest.
      - Owners revoke their own tokens; admins can revoke any.
      - Every token is audited.
- [x] Separate stateless filter chain for `Authorization: Bearer` requests (ADR-36 to 38):
      - each scope opens only its endpoints, and every other endpoint refuses tokens;
      - the owner's current role and account status apply on every request;
      - an invalid token is never rescued by a session cookie;
      - RFC 6750 `invalid_token` / `insufficient_scope` errors;
      - writes are audited as the owner, with `"via": "API token #n"`.
- [x] `GET /api/v1/sites` for clients that need to map site codes to ids
- [x] **Python import client** (`integrations/python-import`, standard library only):
      - modes: offline check, dry run, commit;
      - whole-file validation in one pass, mirroring the server rules (a test keeps them in sync with
        the Java source);
      - each row independent, and reruns are safe;
      - bounded retries; a lost response is reported honestly;
      - a per-row result CSV; exit codes 0/1/2.
- [x] **PHP reporting client** (`integrations/php-reporting`, Laravel 13):
      - read-only: GET routes only and a read-only token, no database of its own;
      - dashboard figures and the work order CSV;
      - every API failure mapped to a clear message and status;
      - optional basic auth.
- [x] `scripts/integration-check.sh`: tokens through the web UI, then both clients against a running stack
- [x] CI: both client test suites on their minimum versions (Python 3.10, PHP 8.3), and the integration
      check against the Compose stack
- [x] 212 automated tests in the Java suite pass (78 unit, 134 integration; the opt-in demo recorder is
      skipped), plus 15 Python and 12 PHP tests

**Phase 7 gate evidence (2026-12-11):**
- **Tests:** `./mvnw clean verify` → BUILD SUCCESS, 78 unit and 135 integration tests (1 skipped, the opt-in
  demo recorder), 0 failures, 4 min 06 s.
  - Coverage: 93.0 % of lines, 77.1 % of branches, 91.7 % of instructions. The new `apitoken` package
    has 95.7 % line coverage.
  - Python client: `python -m unittest` → 15 tests OK (Python 3.10).
  - PHP client: `php artisan test` → 12 tests, 47 assertions, passed (PHP 8.5; the lock file is resolved for
    PHP 8.3, the declared minimum).
- **Rules checked by `ApiTokenIT` (13 tests):**
  - the token is shown once and only its digest is stored;
  - each scope's endpoints are allowed and everything else is refused, including the audit log and
    PATCH;
  - writes need no CSRF token, and are audited with owner and token;
  - demoted, disabled, expired, revoked, malformed and altered tokens are rejected;
  - an invalid token is not rescued by a valid session;
  - supervisors see and revoke only their own tokens; admins see and revoke all;
  - at most 10 active tokens per user.
- **Upgrade:** I started the Phase 6 commit with Compose, then the Phase 7 tree on the **same** volume.
  Flyway applied only V6, and the demo seed was skipped.
- **Live run** against that stack (port 18080):
  1. A supervisor signed in through the real login and created two tokens on the real CSRF-protected
     page. The page was sent `no-store`, and the database held 64-character digests only.
  2. Python offline check of `invalid-assets.csv`: 4 rows rejected, exit 1. The dry run additionally
     found the unknown site.
  3. `sample-assets.csv`: dry run, then commit → 3 created and 1 already present, exit 0. The rerun
     skipped all 4.
  4. The audit trail shows `ASSET_CREATED` by the supervisor, `"via":"API token #1"`.
  5. A wrong token gave exit 2 (401), an unreachable server exit 2 (timeout), and the read-only token
     `--commit` exit 2 (403). The asset was not created.
  6. Laravel client: every figure matched `GET /api/v1/reports/summary` called directly. The site and
     date filters worked, the CSV downloaded as an attachment, a bad filter gave 422 and POST gave 405.
     The token appeared in no page.
  7. After revoking its token in the web UI, the Laravel client answered 502 with an explanation at
     once, while the import token kept working.
  8. `scripts/integration-check.sh http://localhost:18080`: 28/28 checks passed.
- **CI:** GitHub Actions run 48780819411 passed on `480a099` (the Phase 7 commit `c069997` plus a
  `phpunit.xml` fix). All four jobs passed:
  - Java build and tests;
  - both client suites, on Python 3.10 and PHP 8.3;
  - external Tomcat;
  - Compose, with the smoke test and the integration check (28/28) against the running stack.

  The first run on `c069997` failed only in the PHP suite, because `phpunit.xml` listed an empty
  `tests/Unit` directory, which Git does not track.

### Phase 8 checklist
Added after Phase 7, to show JavaScript and D3.js used the way the specification asks: as progressive
enhancement of server-rendered pages (ADR-40).
- [x] Dashboard chart of work orders **created and completed per business date** over the selected
      period and site, drawn with D3.js 7.9.0
- [x] The server renders the figures as an HTML table; `js/dashboard-trend.js` draws the chart from it
      and folds the table away. Without JavaScript the table stays open, and every page still works
- [x] No CSP change: D3 is self-hosted, pinned by version and by a Subresource Integrity hash, and
      checked against the npm registry's published sha512 ([docs/vendored-libraries.md](docs/vendored-libraries.md))
- [x] Accessible: the chart has a text summary for screen readers, and the line for completed orders
      is dashed as well as green, so it does not rely on colour
- [x] `GET /api/v1/reports/trend` returns the same data, from the same service method. It is open to
      `reports:read` tokens
- [x] Days are counted in the Asia/Kuching business zone and zero-filled. Periods are capped at 366 days;
      a longer dashboard period keeps every figure and explains why the chart is missing
- [x] Tests:
      - the local-midnight boundary;
      - the daily totals equal the summary's for 30- and 70-day periods;
      - validation and access rules;
      - the page's integrity hash equals the SHA-384 of the vendored file;
      - the browser test checks that the chart is drawn, with no console errors under the strict CSP
- [x] 216 automated tests in the Java suite pass (78 unit, 138 integration; the opt-in demo recorder is
      skipped)

**Phase 8 gate evidence (2026-12-12):**
- **Tests:** `./mvnw clean verify` → BUILD SUCCESS, 78 unit and 138 integration tests (1 skipped, the
  opt-in demo recorder), 0 failures, 2 min 41 s. Coverage: 93.1 % of lines, 77.5 % of branches,
  91.9 % of instructions; `ReportService` 100 % of lines.
- **Browser:** `WorkOrderWorkflowE2EIT` opened the dashboard in headless Chromium. It found the chart
  with both lines and its text summary, the table folded away and reopening on click, and no console errors.
- **Clean checkout:** I exported the commit with `git archive` and started it with Compose as a separate
  project on port 18080. The smoke test passed every check. The served `d3-7.9.0.min.js` hashed to the
  page's `integrity` value. `GET /api/v1/reports/trend` returned 30 days, with totals (6 created,
  2 completed) equal to the summary's.
- **CI:** GitHub Actions run 48972235387 passed on `e6be7b9`. All four jobs passed: Java build and tests,
  both client suites, external Tomcat, and Compose.

### Phase 9 checklist
Added to show JasperReports alongside the CSV export (ADR-41).
- [x] **PDF export of the work order report** (`GET /api/v1/reports/work-orders.pdf` and a "Download PDF"
      button on the report page): A4 landscape, a filter summary and generation time in the business time
      zone, the column header on every page, "Page X of Y" and a total
- [x] The same `ReportService` query, filters and authorization as the preview and the CSV; open to
      `reports:read` tokens
- [x] The `.jrxml` template is compiled at build time with the JDK compiler
      (`src/build/java/CompileReportTemplates.java`), so the WAR ships no Java compiler. A template error
      fails the build; a missing template stops startup
- [x] DejaVu fonts embedded through the `jasperreports-fonts` extension, so output does not depend on
      fonts installed on the host
- [x] Limited to 2,000 rows per PDF. A larger filter gets a 400 problem response (also when the client
      asks for `application/pdf`), and the report page hides the button and explains why
- [x] Tests:
      - unit tests read the generated PDFs back with OpenPDF: content, filter summary, embedded fonts,
        the header and page numbers on every page, an empty report, literal text, and the limit;
      - integration tests on MySQL: filters, roles, validation, the 2,001-row refusal, and the report
        page link;
      - the smoke test downloads a PDF from every deployment
- [x] Clean-ups from the IDE problem list:
      - `spring-boot-configuration-processor` gives metadata for the `assetops.*` settings;
      - bracketed YAML map keys, checked to bind exactly as before;
      - `commons-logging` excluded, because spring-jcl provides it;
      - the Testcontainers resource-leak warning is documented and suppressed
- [x] 226 automated tests in the Java suite pass (85 unit, 141 integration; the opt-in demo recorder is
      skipped)

**Phase 9 gate evidence (2026-12-12):**
- **Tests:** `./mvnw clean verify` → BUILD SUCCESS, 85 unit and 141 integration tests (1 skipped, the
  opt-in demo recorder), 0 failures, 2 min 48 s. Coverage: 93.0 % of lines, 77.9 % of branches,
  91.9 % of instructions; `WorkOrderPdfExport` 89.1 % of lines.
- **Package:** the WAR contains `WEB-INF/classes/reports/work-orders.jasper`. It contains no `.jrxml`, no
  `ecj` and no `commons-logging`.
- **Clean checkout:** I exported the commit with `git archive` and started it with Compose as a separate
  project on port 18080. The smoke test passed every check, including the two PDF checks in the JRE-only
  image. A PDF of the demo data (6 work orders, 2 flagged overdue) was downloaded and inspected.
- **Review:** [pull request #1](https://github.com/kenn040502/assetops/pull/1).
- **CI:** GitHub Actions run 48975457930 passed on `0787dd0` (the pull request). All four jobs passed:
  Java build and tests, both client suites, external Tomcat (whose smoke test downloads a PDF), and
  Compose.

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
4. `docker compose up --build`, then open <http://localhost:8080> and sign in with a demo account (table below).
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

| Variable | Purpose | Default |
|---|---|---|
| `DB_URL` | JDBC URL | `jdbc:mysql://localhost:3306/assetops?...` |
| `DB_USERNAME` / `DB_PASSWORD` | Database credentials | `assetops` / empty |
| `SPRING_PROFILES_ACTIVE` | `demo` seeds fictional accounts | none |
| `DEMO_USER_PASSWORD` | Password for demo accounts (≥ 12 chars) | required with `demo` |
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
