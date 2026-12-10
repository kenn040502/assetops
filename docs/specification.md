# AssetOps — Enterprise Asset & Maintenance Management System

**Portfolio implementation specification | Independent project targeting the SLB Full Stack Software Engineer vacancy in Kuching**

## 1. Mission
Build a working, demonstrable enterprise web application that helps an industrial maintenance team track equipment, schedule preventive maintenance, assign work orders and monitor overdue inspections. Use synthetic data only. This is not an SLB product or a claim of knowledge of its internal systems.

The supplied vacancy emphasizes Java, PHP, REST APIs, server-side templates, database integration, testing, security and maintainability. Prioritize these capabilities over decorative UI or unnecessary microservices.

## 2. Technology and architecture

| Layer | Choice | Rationale |
|---|---|---|
| Primary backend | Java 25, Spring Boot 3.x, Maven | Business logic, dependency injection, REST APIs |
| Web UI | Thymeleaf, HTML, CSS, minimal vanilla JS | Server-side rendering as advertised |
| Runtime | Apache Tomcat 10.1 via executable WAR or external deployment | Demonstrate servlet deployment |
| Database | MySQL 8.4, Spring Data JPA, Flyway | Relational integrity and versioned migrations |
| Security | Spring Security, session authentication, BCrypt | RBAC and CSRF protection |
| Testing | JUnit 5, Mockito, MockMvc, Testcontainers | Unit and real database integration tests |
| Deployment | Docker Compose, GitHub Actions | Reproducible local environment and CI |
| Optional PHP | Laravel reporting client | Consume read-only reporting API; no direct database access |
| Optional Python | Standard-library CSV validation/import client | Validate and submit equipment records through API |

Pin compatible dependency and container versions. Do not introduce MongoDB, MSSQL, AngularJS, Vue or Node merely to collect keywords. Document how the design could accommodate them. Deliver the Java application before optional integrations.

```mermaid
flowchart LR
  U[Browser] --> W[Spring MVC / Thymeleaf]
  P[Optional PHP reporting client] --> A[REST API]
  Y[Optional Python import client] --> A
  W --> S[Domain services]
  A --> S
  S --> R[JPA repositories]
  R --> D[(MySQL)]
```

Use a modular monolith: controllers call services, services enforce business rules and transactions, repositories handle persistence. REST and MVC controllers share the same services. Use DTOs rather than exposing JPA entities. Keep secrets outside source control.

## 3. Users and permissions

| Action | Admin | Supervisor | Technician |
|---|---|---|---|
| Manage users and roles | Yes | No | No |
| Create/edit assets and plans | Yes | Yes | No |
| View assets | Yes | Yes | Yes |
| Create/assign work orders | Yes | Yes | No |
| Start/complete assigned work | No | No | Yes, own assignments only |
| Verify or reopen completed work | Yes | Yes | No |
| View reports | Yes | Yes | No |

Enforce permissions on the server, including object-level access. Hiding buttons is not authorization.

## 4. Functional requirements

- **FR-01 Authentication:** login, logout, disabled-account enforcement and role-specific navigation. No public registration.
- **FR-02 Assets:** create, view, edit, search and filter by site, category, criticality and status. Retire rather than delete referenced assets.
- **FR-03 Maintenance plans:** define preventive maintenance intervals in days and next due date. Generate work orders manually or through a daily scheduled job. Generation must be idempotent.
- **FR-04 Work orders:** create corrective or preventive jobs, assign technicians, set due dates, priority and description, record completion notes and verify work.
- **FR-05 Inspections:** record inspection outcome (PASS, FAIL, NOT_APPLICABLE), observations and inspection date. A failed inspection can create a corrective order through an explicit action; prevent duplicates.
- **FR-06 Dashboard:** display active assets, open orders, overdue orders, upcoming maintenance and failed inspections. Filter by site and date where applicable.
- **FR-07 Reports:** filter work orders by status, site and date; export CSV with spreadsheet formula-injection protection.
- **FR-08 Audit:** record actor, timestamp, action and entity ID for significant mutations. Audit records must not contain credentials or be editable through normal application routes.

### Work order lifecycle

`OPEN → ASSIGNED → IN_PROGRESS → COMPLETED → VERIFIED`

Supervisor/admin can cancel OPEN or ASSIGNED orders with a reason, or reopen COMPLETED orders to ASSIGNED with a reason. Reject other transitions. Completion requires notes; verification requires a verifier and timestamp. Overdue is a derived flag, not a lifecycle status. An order is overdue when its due date is before the current business date and its status is OPEN, ASSIGNED or IN_PROGRESS. Use Asia/Kuching as the configured business timezone and UTC for stored timestamps.

## 5. Database model

Use BIGINT primary keys, foreign keys, NOT NULL constraints where appropriate, UTC timestamps and optimistic locking on mutable business entities.

| Table | Essential columns |
|---|---|
| users | id, email unique, password_hash, display_name, role, enabled |
| sites | id, code unique, name |
| assets | id, site_id FK, asset_code unique, name, category, criticality, status, commissioned_on, version |
| maintenance_plans | id, asset_id FK, title, interval_days, next_due_date, active, version |
| work_orders | id, asset_id FK, plan_id nullable FK, scheduled_for nullable, assignee_id nullable FK, type, priority, status, description, due_date, completion_notes, completed_at, verified_by nullable FK, verified_at, version |
| inspections | id, asset_id FK, inspector_id FK, inspected_at, outcome, notes, corrective_order_id nullable unique FK |
| audit_events | id, actor_id nullable FK, action, entity_type, entity_id, occurred_at, details |

Add unique constraint on (plan_id, scheduled_for) for generated preventive orders. Index work order status/due date, assignee/status, asset site/status and maintenance plan active/next due date. Validate positive maintenance intervals. Generate each scheduled occurrence transactionally and advance the plan only after successful insertion; test concurrent generation and define catch-up behavior (generate all missed occurrences up to a configurable batch limit).

## 6. REST API contract

Prefix `/api/v1`. Use JSON, pagination (default 20, maximum 100), allowlisted sort fields, Bean Validation and RFC 9457-style problem responses. Return 201 for creation, 200 for successful reads/updates, 400 for invalid input, 401 for unauthenticated, 403 for unauthorized, 404 for missing resources and 409 for invalid transitions or version conflicts.

| Method | Endpoint | Purpose |
|---|---|---|
| GET/POST | /assets | List/create assets |
| GET/PATCH | /assets/{id} | Read/update asset |
| GET/POST | /maintenance-plans | List/create plans |
| PATCH | /maintenance-plans/{id} | Update plan |
| POST | /maintenance-plans/{id}/generate | Generate due orders |
| GET/POST | /work-orders | List/create orders |
| GET | /work-orders/{id} | Read order |
| POST | /work-orders/{id}/assign | Assign technician |
| POST | /work-orders/{id}/start | Start work |
| POST | /work-orders/{id}/complete | Submit completion notes |
| POST | /work-orders/{id}/verify | Verify completion |
| POST | /work-orders/{id}/reopen | Reopen with reason |
| POST | /work-orders/{id}/cancel | Cancel with reason |
| GET/POST | /inspections | List/create inspections |
| POST | /inspections/{id}/corrective-order | Create corrective order |
| GET | /reports/summary | Dashboard metrics |
| GET | /reports/work-orders.csv | CSV export |

Example creation request:

```json
{"assetId": 1, "type": "CORRECTIVE", "priority": "HIGH", "description": "Inspect abnormal pump vibration", "dueDate": "2027-01-15"}
```

Document request/response schemas, filters, permissions and error examples in OpenAPI. For browser requests retain session authentication and CSRF. Optional external clients must use separately scoped, revocable credentials over TLS; do not disable CSRF globally or reuse administrator credentials.

## 7. UI specification

Build responsive, accessible server-rendered pages: login; dashboard; asset list/detail/form; maintenance plans; work order list/detail/form; technician's assigned work queue; inspection form/history; reports; admin user management. Use a consistent neutral palette, sidebar navigation, status badges, clear validation errors, empty states, pagination and confirmation for destructive actions. All core workflows must work without JavaScript. Use synthetic examples such as centrifugal pumps, compressors, generators and pressure sensors at fictional sites.

## 8. Repository layout

```text
assetops/
  pom.xml
  mvnw
  .mvn/
  src/main/java/com/portfolio/assetops/
    config/ security/ asset/ maintenance/ workorder/ inspection/ reporting/ audit/ user/ common/
  src/main/resources/
    templates/ static/ db/migration/ application.yml
  src/test/java/com/portfolio/assetops/
  integrations/php-reporting/       # optional
  integrations/python-import/       # optional
  docs/openapi.yaml
  docs/architecture.md
  docs/demo.md
  Dockerfile
  compose.yaml
  .env.example
  .github/workflows/ci.yml
  README.md
```

Each domain package contains its relevant controller, service, repository, entity and DTOs. Avoid unnecessary abstraction layers.

## 9. Implementation phases and acceptance gates

| Phase | Deliverable | Acceptance gate |
|---|---|---|
| 1 | Maven skeleton, MySQL, Flyway, Docker, security | Clean checkout starts; migrations succeed; three roles can log in with local-only seeded accounts |
| 2 | Asset CRUD and search | Valid assets persist; duplicate codes rejected; unauthorized mutations denied |
| 3 | Work orders and assignment | Full lifecycle works; invalid transitions and cross-user access rejected |
| 4 | Maintenance and inspections | Duplicate generation prevented even under concurrency; failed inspection creates at most one corrective order |
| 5 | Dashboard, reports and audit | Metrics agree with database fixtures; export works; mutations produce audit events |
| 6 | Testing, deployment and documentation | CI passes; external Tomcat deployment verified; README commands tested; demo recorded |
| 7 | Optional PHP/Python integrations | Read-only PHP report and validated Python import work using scoped API access; failure handling documented |

Do not proceed to a later phase until the previous gate passes. Estimate 3–5 weeks part-time for the core application, depending on experience; optional integrations are additional scope, not prerequisites.

## 10. Testing matrix

| Test | Expected result |
|---|---|
| Duplicate asset code | Rejected without duplicate row |
| Technician edits asset | 403 |
| Technician accesses another technician's order | 403 or consistently documented 404 |
| Unauthenticated API request | 401 |
| Browser mutation without CSRF token | Rejected |
| Complete OPEN order | 409 |
| Complete assigned in-progress order without notes | 400 |
| Concurrent updates to same order | One succeeds; stale update rejected |
| Generate same maintenance occurrence twice/concurrently | Exactly one work order |
| Failed inspection corrective action repeated | No duplicate corrective order |
| Overdue boundary at local midnight | Correct classification |
| CSV cell beginning with formula character | Export neutralizes formula execution |
| Database migration from clean instance | Successful |
| Audit on successful mutation | Actor/action/entity recorded; no secrets |

Run `./mvnw verify` in CI. Use Testcontainers MySQL for integration tests, not an H2 substitute. Include at least one end-to-end browser smoke test for the full work-order workflow. Report actual test results; never fabricate coverage or passing tests.

## 11. Deployment and operational requirements

Provide `docker compose up --build` as the local startup command. Compose should include app and MySQL services, health checks, a persistent database volume and environment-based credentials. Supply `.env.example` with placeholders. Do not expose MySQL publicly. Seed demo data only in an explicit demo profile. Provide instructions for `./mvnw clean verify`, WAR packaging and deployment to compatible external Tomcat, including datasource configuration. Validate the deployed application rather than assuming packaging guarantees compatibility.

Use structured logs, health endpoints with restricted sensitive details, safe error pages, transaction boundaries and parameterized database access. Document backup/restore and production limitations. Do not claim production readiness without operational and security validation.

## 12. Portfolio demonstration (5 minutes)

1. Show architecture and running application.
2. Log in as supervisor; create an asset and assign a maintenance order.
3. Log in as technician; start and complete the order.
4. Verify completion as supervisor and show the dashboard change.
5. Demonstrate a forbidden action, an invalid transition and the audit trail.
6. Show REST API documentation, integration tests, CI and Tomcat deployment.

Include screenshots, setup instructions, a short demo recording and architecture decisions in the public repository. Remove secrets and use fictional data. Explain trade-offs: monolith vs microservices, relational integrity, idempotency, authorization and server-side rendering.

## 13. Alignment with the vacancy

| Advertised skill | Portfolio evidence |
|---|---|
| Java / Spring | Core application and domain services |
| PHP / Laravel | Optional reporting client, only claim once built |
| Python | Optional import utility, only claim once built |
| HTML/CSS/JavaScript | Server-rendered UI and progressive enhancement |
| REST APIs | Versioned endpoints and OpenAPI |
| Apache Tomcat | Verified WAR deployment |
| MySQL | Migrations, constraints, transactions, queries |
| Unit/integration testing | Automated test suite and CI |
| Security/maintainability | RBAC, CSRF, audit, modular architecture |
| MSSQL/MongoDB and other bonus frameworks | Not implemented; disclose as gaps |

Source: user-supplied JobStreet advertisement, Full Stack Software Engineer, Schlumberger Business Support HUB Sdn Bhd, Kuching, responsibilities and requirements (lines 39–81). Project scope and architecture are proposed design choices, not employer requirements.

## 14. Coding-agent execution instructions

Implement Phase 1 first in a new repository. Inspect existing files before modifying them. Create real runnable code, not placeholder screens or mock-only endpoints. Run available tests after each phase and report commands, results, changed files and blockers. Never claim deployment or tests succeeded without evidence. Keep a progress checklist in README. If Docker or Java is unavailable, document the exact limitation and provide reproducible commands. Do not add optional integrations until core acceptance gates pass. At completion, provide a clean-checkout setup guide and a list of remaining limitations.

**Definition of done:** a reviewer can start the application from a clean checkout, authenticate with demo roles, execute the full maintenance workflow, inspect real persisted records, reproduce automated tests and understand the architecture without assistance.
