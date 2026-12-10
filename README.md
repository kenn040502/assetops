# AssetOps — Enterprise Asset & Maintenance Management

AssetOps helps an industrial maintenance team track equipment, schedule preventive maintenance,
assign work orders and monitor overdue inspections. It is an independent portfolio project built
with **Java 21, Spring Boot 3.5, Thymeleaf, MySQL 8.4, Flyway and Spring Security**, deployable as
a WAR to Apache Tomcat 10.1.

> All data is synthetic and every site, asset and person is fictional. This is not an SLB product
> and makes no claim of knowledge of any company's internal systems.

- Architecture and decision log: [docs/architecture.md](docs/architecture.md)
- Product specification: [docs/specification.md](docs/specification.md)

## Progress

| Phase | Scope | Status |
|---|---|---|
| 1 | Maven skeleton, MySQL, Flyway, Docker, security | **Done** — gate verified (see below) |
| 2 | Asset CRUD and search | **Done** — gate verified (see below) |
| 3 | Work orders and assignment | **Done** — gate verified (see below) |
| 4 | Maintenance plans and inspections | Not started |
| 5 | Dashboard, reports and audit | Not started |
| 6 | Testing, deployment (external Tomcat) and documentation | Not started |
| 7 | Optional PHP / Python integrations | Not started |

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
Testcontainers). Maven itself is downloaded by the wrapper.

```bash
./mvnw clean verify          # unit tests (*Test) + integration tests (*IT)
./mvnw test                  # unit tests only, no Docker needed
```

On Windows use `mvnw.cmd` instead of `./mvnw`.

## Running outside Docker

```bash
./mvnw clean package -DskipTests
DB_URL='jdbc:mysql://localhost:3306/assetops?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true' \
DB_USERNAME=assetops DB_PASSWORD=... \
SPRING_PROFILES_ACTIVE=demo DEMO_USER_PASSWORD=... \
java -jar target/assetops.war
```

The database must exist and be empty or previously migrated by Flyway. Deployment to an external
Tomcat 10.1 is documented and verified in Phase 6.

## Configuration

| Variable | Purpose | Default |
|---|---|---|
| `DB_URL` | JDBC URL | `jdbc:mysql://localhost:3306/assetops?...` |
| `DB_USERNAME` / `DB_PASSWORD` | Database credentials | `assetops` / empty |
| `SPRING_PROFILES_ACTIVE` | `demo` seeds fictional accounts | none |
| `DEMO_USER_PASSWORD` | Password for demo accounts (≥ 12 chars) | required with `demo` |
| `SESSION_COOKIE_SECURE` | Mark session cookie `Secure` (set `true` behind HTTPS) | `false` |
| `assetops.business-timezone` | Zone for business dates such as "overdue" | `Asia/Kuching` |

## API

Base path `/api/v1`, JSON, session authentication with CSRF for browser clients. Errors use
RFC 9457 `application/problem+json`. Interactive documentation (signed in): `/swagger-ui.html`.

| Method | Endpoint | Who | Notes |
|---|---|---|---|
| GET | `/api/v1/me` | any signed-in user | caller identity |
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

Example (from a signed-in browser session, CSRF token in `X-CSRF-TOKEN`):

```http
POST /api/v1/assets
{"assetCode":"RSP-C-150","name":"Booster compressor","siteId":2,"category":"COMPRESSOR","criticality":"MEDIUM"}
→ 201 Created, Location: /api/v1/assets/15

PATCH /api/v1/assets/15
{"criticality":"HIGH","version":0}
→ 200 OK (version 1); repeating with "version":0 → 409 Version conflict
```

## Known limitations (current phase)

- Session revocation uses an in-memory registry: correct for one instance; clustering would need a
  shared session store.
- Maintenance plans, inspections, dashboard metrics, reports and the audit log follow in Phases 4–5.
- Work orders have no attachments or parts/labour tracking; the history is shown in full on the detail page.
- Asset text search uses `LIKE '%…%'`, which cannot use an index: fine for thousands of assets, but a
  much larger register would need a full-text index.
- PATCH cannot clear `commissionedOn` (null means "unchanged"); asset codes cannot be renamed by design.
- Not production-ready: no TLS termination, backup automation or load testing yet (Phase 6 documents these).
