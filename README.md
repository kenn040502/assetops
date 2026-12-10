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
| 2 | Asset CRUD and search | Not started |
| 3 | Work orders and assignment | Not started |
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
RFC 9457 `application/problem+json`. Implemented so far: `GET /api/v1/me`.
Interactive documentation (signed in): `/swagger-ui.html`.

## Known limitations (current phase)

- Session revocation uses an in-memory registry: correct for one instance; clustering would need a
  shared session store.
- Only the user/security module exists; asset, maintenance, work-order, inspection, reporting and
  audit modules follow in Phases 2–5.
- Not production-ready: no TLS termination, backup automation or load testing yet (Phase 6 documents these).
