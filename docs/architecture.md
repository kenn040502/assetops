# AssetOps architecture and decisions

This document records how the system is structured and why. It is updated at the end of each
implementation phase. The full product specification is in [specification.md](specification.md).

## Shape: a modular monolith

```mermaid
flowchart LR
  U[Browser] --> W[Spring MVC + Thymeleaf]
  C[API clients] --> A[REST API /api/v1]
  P[PHP reporting client] -- bearer token --> A
  Y[Python import client] -- bearer token --> A
  W --> S[Domain services]
  A --> S
  S --> R[Spring Data JPA repositories]
  R --> D[(MySQL 8.4)]
  F[Flyway migrations] --> D
```

One deployable WAR, organised by business domain rather than by technical layer:

| Package | Responsibility |
|---|---|
| `config` | Typed settings (`AssetOpsProperties`), clock, demo-profile seeding |
| `security` | Filter chain, login, principal, problem responses for 401/403, session revocation |
| `user` | Accounts, roles, admin user management, `/api/v1/me` |
| `common` | Shared base entity, exceptions, business calendar, exception-to-response mapping |
| `asset` | Sites and the asset register: entities, search specification, service, web + REST controllers, demo data |
| `reporting` | Dashboard metrics and daily trend (D3 chart, Phase 8), work order report with CSV and PDF (JasperReports, Phase 9) export |
| `maintenance`, `workorder`, `inspection` | Preventive plans, the work-order lifecycle, inspections |
| `audit` | Append-only audit trail and its admin page |
| `apitoken` | Personal API tokens: issue, revoke, authenticate (Phase 7) |

The optional clients in `integrations/` are separate programs. They reach AssetOps only through
the REST API, never through its database.

Each domain package contains its own controller(s), service, repository, entity and DTOs.
Controllers stay thin; **services own business rules and transaction boundaries**; repositories
only persist. Browser (MVC) and REST controllers call the same services, so rules cannot drift
between the two interfaces.

## Decision log

### ADR-01 Monolith instead of microservices
A maintenance team's workload is modest and the domain is tightly coupled (work orders reference
assets, plans and users in one transaction). A single deployable gives ACID transactions across
these aggregates, one database to back up and a simple local setup. Package boundaries keep the
code modular so a module could be extracted later if it ever needed independent scaling.

### ADR-02 Flyway owns the schema; Hibernate only validates
`spring.jpa.hibernate.ddl-auto=validate`. Every schema change is a reviewed, versioned SQL
migration, and the application refuses to start if entities and schema disagree. Integration
tests start from an empty MySQL container, so each test run proves migrations work on a clean
instance.

### ADR-03 Real MySQL in tests (Testcontainers), not H2
Behaviour that matters here (unique keys, CHECK constraints, locking, isolation, time zones)
differs between H2 and MySQL. Unit tests (`*Test`, Surefire) need no Docker; integration tests
(`*IT`, Failsafe) run against `mysql:8.4`. `./mvnw verify` runs both.

### ADR-04 Session authentication with CSRF everywhere
The primary client is a server-rendered browser UI, so a server-side session with an
`HttpOnly`, `SameSite=Lax` cookie is the simplest secure option. CSRF protection is **not**
disabled for `/api/**`, because a logged-in browser can call the API too. Non-browser clients
use separately scoped, revocable API tokens (ADR-36) rather than a global CSRF exemption or shared
admin passwords.

### ADR-05 Authorization in depth
URL rules in `SecurityConfig` are a coarse first guard (e.g. `/admin/**` requires ADMIN).
Every service method that mutates data carries `@PreAuthorize`, and object-level rules
(e.g. a technician may act only on orders assigned to them) are checked inside services
against the principal's database id. Hiding a button is never treated as authorization;
tests call services directly to prove the service layer denies on its own.

### ADR-06 Immediate effect of account changes
When an admin disables a user, changes their role or resets their password, the service publishes
`UserAccessChangedEvent`; after the transaction commits, `SessionRevocationListener` expires that
user's sessions through Spring Security's `SessionRegistry`. Their next request returns to the login
page (or 401 for the API). Limitation: the registry is in-memory, so this holds for a single
application instance; a clustered deployment would need a shared session store (e.g. Spring Session JDBC).

### ADR-07 API errors as RFC 9457 problem details
`ApiExceptionHandler` maps domain exceptions to `application/problem+json`:
`NotFoundException`→404, `ConflictException` and optimistic-lock failures→409,
`BusinessRuleException` and Bean Validation→400, access denied→403. Unauthenticated API calls get
a 401 problem rather than a redirect to the login page. Unexpected errors are logged and returned
as a generic 500 without internals. Browser pages use a safe HTML error page that never shows
stack traces or exception messages (`server.error.include-*: never`).

### ADR-08 Time: UTC storage, Asia/Kuching business date
Timestamps are `Instant`s stored in `DATETIME(6)` as UTC (`hibernate.jdbc.time_zone=UTC`, JDBC
`connectionTimeZone=UTC`). Business-date rules (due dates, overdue) use `BusinessCalendar.today()`,
which evaluates an injectable `Clock` in the configured `assetops.business-timezone`
(default `Asia/Kuching`, UTC+8). Tests use a fixed clock to check the local-midnight boundary.

### ADR-09 Optimistic locking on mutable entities
Mutable entities extend `AuditableEntity`, which carries a JPA `@Version`. Edit forms round-trip
the version the user saw; a stale submission is rejected with 409 instead of overwriting someone
else's change.

### ADR-10 Server-side rendering without JavaScript dependence
Thymeleaf templates with a single hand-written stylesheet; every workflow is a plain HTML form
post, so the application works with JavaScript disabled. A strict Content-Security-Policy
(`script-src 'self'`, no inline scripts or styles) is enabled from the start, which keeps
future pages honest.

### ADR-11 Demo data only in an explicit profile
`DemoDataSeeder` runs only with the `demo` profile, is idempotent, and takes its password from
`DEMO_USER_PASSWORD` (refusing to start if it is missing or shorter than 12 characters). Without
the profile the database contains no known accounts.

### ADR-12 Executable WAR
Packaging is `war` with `spring-boot-starter-tomcat` in `provided` scope. The same artefact runs
with `java -jar` (embedded Tomcat 10.1, used by Docker) and deploys to an external Tomcat 10.1
(`SpringBootServletInitializer`). External-Tomcat deployment is verified in Phase 6.

### ADR-13 Assets are retired, not deleted, and retirement is terminal (Phase 2)
Work orders, plans and inspections will reference assets; deleting an asset would either break
foreign keys or erase history. There is no DELETE endpoint. `RETIRED` is a status, reached through an
explicit confirmation page (web) or `PATCH {"status":"RETIRED"}` (API), and a retired asset rejects
further edits with 409. Making it terminal keeps the rule simple; un-retiring would need its own
audited action if ever required.

### ADR-14 Asset codes are canonical and immutable (Phase 2)
Codes are equipment tag identifiers. They are stored in upper case and the column collation is
case-insensitive, so `p-101` and `P-101` collide in both the application check and the database
unique key. The service checks first for a friendly error, but the **unique constraint is the source
of truth**: a concurrent duplicate that passes the check loses at insert time and is mapped to 409.
An integration test runs six concurrent creates and asserts exactly one row. Codes cannot be changed
after creation (`updatable = false`), so printed tags and external references stay valid.

### ADR-15 Strict API input, lenient browser filters (Phase 2)
The JSON API rejects any invalid input with 400 (unknown enum, page size over 100, sort field not in
the allowlist), because a silent fallback would hide client bugs. Browser list pages parse filter
parameters leniently: an unparseable value such as a stale `?status=BOGUS` bookmark is dropped and the
page still renders. Paging and sorting are validated the same way in both, since they are generated by
the application itself.

### ADR-16 Query safety for search (Phase 2)
Search uses JPA Criteria (`AssetSpecifications`), so every value is a bound parameter. User text is
lower-cased and `%`, `_` and `\` are escaped before being wrapped in `%…%`, so typed wildcards match
literally. Sorting is restricted to an allowlist and always ends with `id` for stable paging. The list
query uses an entity graph to load each asset's site in the same SQL statement (no N+1). Pagination
links are built with `UriComponentsBuilder…encode()`, so search text cannot inject extra query
parameters.

### ADR-17 Work-order state machine lives in the entity (Phase 3)
`WorkOrder` owns its transitions (`assign`, `start`, `complete`, `verify`, `reopen`, `cancel`). Each
transition checks the current status and throws a 409 when it is not allowed, and the mutators are
package-private, so only `WorkOrderService` can drive them. A parameterized unit test checks every
status × action pair against the specification's table. CHECK constraints in V3 repeat the key
invariants (for example, VERIFIED requires a verifier and a time; CANCELLED requires a reason), so a
bug or a manual SQL edit cannot leave a row in an impossible state.
Services check in a fixed order: visibility (404), version (409), state (409), input (400). Callers
therefore never learn anything about an order they cannot see, and a stale form shows a version
conflict before any validation message.

### ADR-18 Explicit action endpoints instead of a generic status PATCH (Phase 3)
The API exposes `POST /work-orders/{id}/start`, `/complete` and so on, not `PATCH {"status":…}`. Each
action has its own role rule in `SecurityConfig` and in `@PreAuthorize`, its own required inputs
(notes, reason, assignee) and its own event. A generic status field would push all of that into
conditional validation, and authorization would depend on the request body.

### ADR-19 Other technicians' work is invisible (404, not 403) (Phase 3)
A technician who asks for an order assigned to someone else gets the same 404 as for a missing id,
both on read and on every action, and list queries are always forced to their own assignee id
whatever filter they send. Returning 403 would confirm that the id exists and leak workload
information between users. Managers see all orders.

### ADR-20 Write order under concurrency: versioned update before the event insert (Phase 3)
Every transition updates the order (with a `version` check) and appends a `work_order_events` row. The
first implementation inserted the event first. In InnoDB, the foreign-key check on that insert takes a
shared lock on the parent order row. With several concurrent requests, each held the shared lock and
then needed an exclusive lock for the update, so MySQL detected a deadlock and the losers got 500s.
The integration test with four concurrent verifications caught this. The service now flushes the
versioned UPDATE first, so the first writer takes the exclusive lock, the others wait and then match
zero rows, and they get a clean 409 "Version conflict". As a safety net, any remaining lock failure
(a deadlock victim or a lock-wait timeout) maps to 409 "Concurrent update", never 500. The test asserts
exactly one success and three version conflicts.

### ADR-21 Append-only history instead of the general audit log (Phase 3)
Work-order events are domain history, shown to users on the detail page. They are written in the same
transaction as the change, have no update or delete path, and record the actor, the from/to status
and a note: completion notes, the cancel/reopen reason, and the previous notes when an order is
reopened, so nothing is lost when an order goes round the loop again. The cross-cutting audit log
for security-relevant actions is a separate concern (Phase 5).

### ADR-22 Idempotent preventive generation: row lock, unique key, advance in the same commit (Phase 4)
Each plan occurrence is generated in its own transaction:
1. `SELECT … FOR UPDATE` on the plan row.
2. If `next_due_date` is inside the horizon, insert the PREVENTIVE order for `(plan_id, scheduled_for)`.
   The insert is skipped if that order already exists.
3. Advance `next_due_date` by the interval and commit.

The plan therefore moves forward only if the insert committed, and a concurrent generator (a manual
**Generate** click, a second instance's nightly job) waits on the lock, then reads the advanced date
and finds nothing to do. The unique key `uk_work_orders_plan_occurrence` is the last line of defence
if anything ever bypasses the lock. A row lock was chosen over "insert and catch the duplicate-key
error": after a constraint violation the Hibernate session cannot be reused, and every attempt would
still have to advance the plan.

Lock order matches ADR-20: the plan row is locked first, and the child inserts only take shared
locks on rows this transaction already holds. An integration test runs three API calls and three
nightly-job runs at the same time and asserts exactly one order and one advance. Another test
inserts a duplicate occurrence directly with SQL and asserts that the unique key rejects it.

### ADR-23 Generation horizon and catch-up (Phase 4)
Orders are generated for occurrences due up to `horizon-days` (default 7) after the business date, so
technicians see preventive work a week ahead. If the job has not run for a while, or a plan's date
is pushed back, the missed occurrences are generated oldest first. Each is a real, overdue order,
because skipping them would hide missed maintenance. A run handles at most
`max-occurrences-per-run` (default 12) occurrences per plan. The API reports `limitReached: true`,
and the next run (nightly, or another click) continues where this one stopped. This bounds the work
and lock time per run if a plan was dormant for years. Editing a plan affects only future
occurrences. If a plan is moved back to a date that already has an order, that occurrence is
reported as `created: false` and skipped.

### ADR-24 The nightly job runs without a user (Phase 4)
The scheduler (`@Scheduled`, 00:15 business time, configurable, disabled with
`MAINTENANCE_SCHEDULER_ENABLED=false`) has no authenticated user. Generated orders and their CREATED
event therefore allow a null creator/actor, shown as "Maintenance scheduler". A CHECK constraint
limits this to generated orders (`created_by IS NOT NULL OR plan_id IS NOT NULL`), so no other path
can write an anonymous order. A fake "system" user account was rejected because it would be a
login-capable identity with no owner. Manual generation records the user who clicked. The job is
safe on several instances (ADR-22), so no distributed scheduler lock (ShedLock, Quartz cluster) is
needed for correctness.

### ADR-25 At most one corrective order per failed inspection (Phase 4)
Raising the corrective order locks the inspection row (`SELECT … FOR UPDATE`). It then checks the
version, the outcome (FAIL) and that no order is linked yet. It creates the work order through
`WorkOrderService.create` (the same validation and permissions as any order) and stores
`corrective_order_id`, all in one transaction. A repeated or concurrent request waits on the lock and
then gets 409; if the work order input is invalid, everything rolls back and the inspection stays
"awaiting correction". The database adds two guarantees: `corrective_order_id` is unique, so one
order cannot be claimed by two inspections, and a CHECK allows a link only on FAIL rows. A test fires
five concurrent requests and asserts one 201, four 409s and one work order.

### ADR-26 Who records inspections (Phase 4)
The specification's permission table does not mention inspections. Technicians are the people who
inspect equipment, so every signed-in role may record and read inspections, and the inspector is
always the caller, never a request field. Creating the corrective work order is a manager action,
consistent with "Create/assign work orders: Admin, Supervisor". Inspections are immutable records;
there is no edit or delete route. Inspection times are entered as business-local date-times (the
HTML `datetime-local` control), stored in UTC, and cannot be in the future.

### ADR-27 Audit events are written in the same transaction as the change (Phase 5)
`AuditService.record` uses `Propagation.MANDATORY`: it refuses to run outside a transaction, and it
joins the service's transaction, so the audit row commits or rolls back with the change it describes.
A rejected mutation (validation error, 409) therefore leaves no audit row, and a committed change
cannot lack one. The actor is taken from the security context, never from a request field; it is null
only for the nightly job (ADR-24). Sign-in events have no business transaction, so
`recordStandalone` writes them in their own (`REQUIRES_NEW`). Rejected: an asynchronous event
listener or a separate log file, both of which can lose events or record changes that rolled back.
Edge case, found by reasoning rather than testing: the audit row's foreign key takes a shared lock on
the actor's `users` row, so two administrators editing *each other's* accounts at the same instant can
deadlock in InnoDB. One of them gets 409 (the existing handler for pessimistic-lock failures) and
can retry. Nothing is written half-way.

### ADR-28 The audit log is append-only and holds no credentials (Phase 5)
The `AuditEvent` entity is `@Immutable`, and its repository extends Spring Data's bare `Repository`,
exposing only `save`, `count` and `search`, so there is no update or delete method to call. The API
and page are GET-only and admin-only. Details are a small JSON object built from a map; `serialize`
refuses any key containing `password`, `secret`, `token`, `hash` or `credential` (it throws, so a
developer mistake fails tests instead of leaking), and truncates to 2000 characters. A password reset
records only that it happened. For a failed sign-in, the typed user name is not stored, because
people sometimes type a password into that field. If it matches an account, the event references that
account's id; otherwise it records "unknown account". Tamper evidence against a database
administrator (hash chaining, write-once storage) is out of scope and listed as a limitation.

### ADR-29 Reporting queries use SQL directly (Phase 5)
The summary is a handful of aggregate queries (`COUNT`/`SUM(CASE…)`) through
`NamedParameterJdbcTemplate`, not entity loading: the dashboard must not pull thousands of rows to
count them. Queries are fixed strings with optional fragments chosen in code and every value bound
as a parameter, so there is no string concatenation of user input. The date field of the report is an
enum mapped to a fixed column name. Timestamps are stored in UTC; a business-date range
`[from, to]` is converted to UTC instants `[from 00:00, to+1 00:00)` in Asia/Kuching before binding.

### ADR-30 Dashboard definitions match the lists they link to (Phase 5)
Each figure has one definition, shared with the filtered list a tile links to. "Outstanding" is
OPEN + ASSIGNED + IN_PROGRESS. "Overdue" is outstanding with a due date before the business date,
the same rule as the work-order list. "Upcoming maintenance" is active plans due within 30 days,
including overdue plans. "Awaiting correction" is a FAIL inspection with no corrective order, at any
date, because an old unaddressed failure still needs action. Snapshot figures (states, overdue,
upcoming) ignore the date range; flow figures (created, completed, failed inspections) use it.
`ReportingIT` asserts that each figure equals the `totalElements` of its linked list.

### ADR-31 CSV formula injection is neutralised at the writer (Phase 5)
Spreadsheet programs execute cells beginning with `=`, `+`, `-` or `@` (and tab or CR in some
versions), so a work-order description such as `=HYPERLINK(...)` could run when a manager opens the
export. `CsvWriter.cell` prefixes such cells with `'` (OWASP's recommendation) and quotes every
cell per RFC 4180, doubling embedded quotes. Doing it in the single writer, rather than at input,
keeps stored data unchanged and protects every column, including ones added later. Every value is
treated as text, so a negative number would also be prefixed; the export has no signed numeric
columns, so this costs nothing today. The export
counts rows first, so authorization and validation fail with a normal error response before any byte
of the file is sent, and is capped at 50,000 rows.

### ADR-32 Who sees reports and the audit log (Phase 5)
Following the specification's permission table, reports and the dashboard figures are for
administrators and supervisors. Technicians see their own counts (assigned, in progress, overdue,
awaiting verification) and queue on the dashboard. The audit log contains user administration and
sign-in events, so it is limited to administrators. Both rules are enforced by URL patterns and by
`@PreAuthorize` on the services.

### ADR-33 One real-browser test of the full workflow (Phase 6)
The specification requires an end-to-end browser smoke test of the work-order workflow.
`WorkOrderWorkflowE2EIT` drives headless Chromium through Playwright against the application on a
real port. It runs with the real security chain, CSRF tokens, Content-Security-Policy and a MySQL
Testcontainer, and each user has a separate browser session. It is one test on purpose: MockMvc
integration tests already cover the rules and edge cases quickly. The browser test proves the pieces
work together as a user meets them: forms, redirects, cookies, CSP. It also fails on any browser
console error. Playwright was chosen over Selenium because it ships a pinned browser, records video and
waits for elements automatically, which avoids timing flakiness. The build installs only Chromium, in
`pre-integration-test`. Each run records video and screenshots (`target/e2e`), which CI keeps as
artefacts. The opt-in `DemoWalkthroughIT` reuses the approach to record the captioned demonstration.

### ADR-34 External Tomcat: container-managed datasource, one JDBC driver (Phase 6)
Under an external Tomcat the datasource is a JNDI resource in the context file
(`deploy/tomcat/assetops.xml.example`), and `spring.datasource.jndi-name` makes Spring Boot use it.
This is the conventional Tomcat arrangement: operators manage credentials and pool sizes in Tomcat,
and the WAR carries no environment-specific settings. The MySQL driver is a `provided` dependency.
Spring Boot packages it in `WEB-INF/lib-provided`, which `java -jar` uses and an external container
ignores, so Tomcat loads exactly one driver, from its own `lib`. The first deployment had the driver in
both places, and Tomcat logged driver and thread memory-leak warnings on shutdown. After the change the
shutdown log has none. Spring Boot's `server.*` settings do not reach an external container, so the
context file sets `SameSite=Lax` itself (see the table in [deployment.md](deployment.md)).

### ADR-35 Deployments are checked by the same smoke test everywhere (Phase 6)
`scripts/smoke-test.sh` checks a running instance over HTTP in 43 steps:
- health, sign-in per role and session-cookie attributes;
- every main page, and that every link carries the context path;
- authorization, reports and the CSV export;
- the error page, and an audited change.

It runs against the README's Docker Compose quick start and the official Tomcat image in CI, and it
was run against a standalone Tomcat on Windows. A deployment is called verified only when this script
passes against it, not because the WAR builds. It was itself checked by running it with a wrong
password: 28 checks failed and the exit code was non-zero.

### ADR-36 Personal API tokens for external clients (Phase 7)
External clients authenticate with a bearer token that a manager creates under **API tokens**.
- **Owner:** a token acts for the user who created it, and the audit trail records that user, with
  `"via": "API token #n"` added to the event's details.
- **Scopes:** `reports:read`, `assets:read` and `assets:write`. Each opens a short list of endpoints.
  `GET /api/v1/me` accepts any token; every other path refuses all tokens, so no token can read the
  audit log, manage users or move work orders.
- **Effective access is the intersection** of the token's scopes and the owner's *current* role. The
  owner is loaded from the database on every request, so demoting or disabling the account takes
  effect on the next call, as it does for sessions (ADR-06). The service-layer `@PreAuthorize` checks
  still apply, because the principal is the owner.
- **Creation:** only admins and supervisors can create tokens. A token must expire within 365 days,
  and a user can hold at most 10 active tokens.
- **Revocation:** the owner can revoke a token, and an admin can revoke anyone's. Other users' tokens
  are invisible to supervisors (404, as in ADR-19).

Alternatives rejected:
- *Basic auth with the user's password:* it hands the full account to a script and cannot be scoped
  or revoked separately.
- *OAuth 2 client credentials with an authorization server:* correct for an organisation with an
  identity provider, but a second server would be out of proportion for two internal clients. The
  scope names follow the OAuth convention (`SCOPE_…` authorities), so moving to an authorization
  server later would mainly replace the token lookup.

### ADR-37 Tokens are stored as SHA-256 digests and shown once (Phase 7)
- **Format:** a token is `aop_` followed by 32 random bytes (base64url). The prefix makes a leaked
  token easy to spot with secret scanners.
- **Storage:** the database keeps only the SHA-256 digest and the last four characters. BCrypt is
  right for passwords because people choose guessable ones. A 256-bit random token cannot be guessed,
  and a fast digest lets the server look a token up by its hash on every request.
- **Display:** the token is rendered once, in the response to the create request, with
  `Cache-Control: no-store`. It is not put in the session for a redirect.
- **Input checks:** a malformed token is rejected before any database query.
- **Usage tracking:** the last-used time is written at most once a minute, by an update that leaves
  the row's version alone, so it never conflicts with a revocation.

### ADR-38 A separate stateless filter chain for bearer requests (Phase 7)
A request goes to the token chain only if it is on `/api/**` and carries `Authorization: Bearer`.
- **State:** the chain creates no session, and CSRF is off there. A browser never attaches this
  header by itself, so a forged cross-site request cannot carry a token.
- **No fallback:** a request that presents a token is judged on that token alone. If the token is
  invalid, the answer is 401, even when a valid session cookie came with it.
- **Errors:** responses use RFC 6750 codes in `WWW-Authenticate`. `invalid_token` comes with 401 and
  `insufficient_scope` with 403, so a client can tell whether to fix its token or its request.
- **Browser pages:** bearer headers on them are ignored. A token never opens the web UI.

The session chain is unchanged, so browser API calls still need CSRF tokens.

### ADR-39 Integration clients: read-only PHP, validating Python (Phase 7)
- **PHP reporting client:** a Laravel application with only GET routes, holding a token with
  `reports:read` and `assets:read`. It cannot change data, because the token cannot.
  - Retries cover connection failures and 502/503/504 only. Each API failure becomes a plain message
    with a matching status: 502 for a refused token or scope, 503 for an unavailable API, 422 for a
    rejected filter.
  - It has no login of its own. Optional basic auth protects it whenever anyone but the operator can
    reach it.
- **Python import client:** standard library only. It validates the whole file first, so every
  problem is reported in one pass.
  - **Dry run (default):** asks the server which sites exist and which codes are taken.
  - **Commit:** creates rows one by one. A rejected row does not stop the others. Rerunning is safe,
    because existing codes are skipped and a 409 means "already there".
  - **Lost responses:** a create is retried after a connection failure. If the retry then gets 409,
    the report says so instead of claiming success.
  - **Exit codes:** 0 all fine, 1 rows rejected, 2 aborted.
  - **Drift check:** a test compares its enumerations and code pattern with the Java source.

### ADR-40 JavaScript only as progressive enhancement: a D3 chart drawn from a server-rendered table (Phase 8)
The dashboard shows work orders created and completed per business date over the selected period.
- **The table is the source of truth.** The server renders the daily figures as an HTML table inside an
  open `<details>`, with the values in `data-*` attributes. `js/dashboard-trend.js` reads that table and
  draws a D3 line chart, then folds the table away. Without JavaScript, or if D3 fails to load, the table
  stays open, so ADR-10 still holds: nothing depends on the script.
- **No new request and no CSP change.** The chart needs no API call, so there is no second round trip,
  no extra authorization path, and nothing for a session or CSRF rule to get wrong. The scripts are
  self-hosted (`script-src 'self'`), add no inline styles (only classes and SVG attributes), and never
  evaluate strings. The browser test fails on any console error, so a CSP violation would fail the build.
- **D3 is vendored and pinned.** `d3-7.9.0.min.js` was taken from the npm tarball after checking it
  against the registry's published sha512, and the page loads it with a Subresource Integrity hash. An
  integration test recomputes the file's SHA-384 and compares it with the page, so an upgrade cannot
  ship with a stale hash ([vendored-libraries.md](vendored-libraries.md)).
- **One query, two interfaces.** `ReportService.dailyTrend` serves both the dashboard and
  `GET /api/v1/reports/trend` (covered by the `reports:read` token scope). It uses the same predicates
  as the summary, and a test checks that the daily totals equal the summary's period figures.
- **Business dates are bucketed in Java.** Timestamps are read as UTC and converted with the configured
  business zone, because MySQL `CONVERT_TZ` with a named zone needs time zone tables that a stock
  container does not load. A period is capped at 366 days, which keeps the chart readable and bounds
  the rows read. A longer dashboard period still shows every figure, with a note instead of the chart.

### ADR-41 PDF reports with JasperReports, compiled at build time (Phase 9)
The work order report can be downloaded as a printable PDF, next to the CSV.
- **One query for every format.** `WorkOrderPdfExport` reads rows from `ReportService.export`, the
  same filters, authorization and ordering as the preview and the CSV, so they cannot disagree. The
  service formats every value (labels, dates in the business zone); the template only lays them out.
- **Templates are compiled during the build, not at run time.** By default JasperReports compiles
  `.jrxml` expressions at run time with the Eclipse JDT compiler. Its `jasperreports-jdt` module brings
  `ecj` 3.21 (2020), which predates Java 21, and it would put a Java compiler inside the production
  WAR. Instead, `exec-maven-plugin` runs `src/build/java/CompileReportTemplates.java` in
  `process-classes`. It compiles `src/main/jasperreports/*.jrxml` with the JDK's own compiler
  (`JRJavacCompiler`) into `target/classes/reports/*.jasper`. The WAR ships the compiled template and
  no compiler. A template error fails the build, and a missing template stops the application at
  startup rather than on the first download.
- **Fonts are embedded.** The `jasperreports-fonts` extension supplies DejaVu, and every PDF embeds it.
  Output is therefore identical on a developer machine, in the JRE-only container and on an external
  Tomcat, and does not depend on fonts installed on the host. A unit test checks the embedded font.
  The smoke test downloads a PDF from every deployment that CI runs (Compose and external Tomcat).
- **Bounded memory.** A PDF is built in memory, so one file holds at most 2,000 rows. A larger filter
  is refused with a 400 problem response before any row is read. The report page hides the PDF
  button for such a filter and says why. The CSV streams and stays the tool for large extracts.
- **Text is never markup.** Text fields use JasperReports' default plain-text markup, and expressions
  only read parameters and fields. Descriptions containing `<b>` or `${…}` are printed literally (unit test).
- **No `produces` condition on the endpoint.** Spring would apply it to the error response too, so a
  refusal could become a 406 instead of a readable problem+json. An integration test asks for
  `application/pdf` and still receives the 400 problem.
- **Licence.** JasperReports Library is LGPL-3.0. It is used unmodified as a separate library jar, which
  the LGPL allows in an application under any licence.

## Technologies deliberately not used
MongoDB, MSSQL, AngularJS, Vue and Node are not included; they would add surface area without
serving a requirement. The design could accommodate them: repositories isolate persistence (an
MSSQL dialect would mainly need migration scripts translated), and the versioned REST API is the
integration point for any separate SPA front end.
