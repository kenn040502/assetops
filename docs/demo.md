# Five-minute demonstration

**Recording:** [assetops-demo.webm](demo/assetops-demo.webm) (under two minutes, captioned, no audio). It
was recorded automatically by `DemoWalkthroughIT` against the fictional demo data. Open it in any browser,
or record it again with:

```bash
./mvnw verify -Dtest=NONE -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=DemoWalkthroughIT -Ddemo.record=true
# output: target/demo/assetops-demo.webm and target/demo/*.png
```

## Live script

Preparation: `cp .env.example .env && docker compose up --build`, then open <http://localhost:8080>. All
demo accounts use the `DEMO_USER_PASSWORD` value from `.env`.

| # | Do | Point out |
|---|---|---|
| 1 | Show [architecture.md](architecture.md) (one diagram, decision log), then sign in as `supervisor@assetops.test` | Modular monolith; Flyway-owned MySQL schema; dashboard figures come from SQL and each tile opens the matching list |
| 2 | **Assets → New asset**, then **New work order** on its page, assigned to Tariq Technician | Server-side validation; unique, immutable asset codes; assignee must be an enabled technician |
| 3 | Sign out; sign in as `tech1@assetops.test`; **My work** → open the order → **Start work** → **Complete work** with notes | A technician sees only their own orders (another technician's order is a 404); only the assignee can start or complete |
| 4 | Sign out; sign in as supervisor → **Verify completion**; back to the **Dashboard** | History records each step; "completed in period" went up by one |
| 5 | As tech1, open `/reports` → 403. In Swagger UI or the browser console, `POST …/cancel` on the verified order → 409 "Cannot cancel a work order that is verified". As `admin@assetops.test`, open **Audit log** | Authorization is enforced on the server, not by hiding buttons; the state machine is in the entity; audit rows are written in the same transaction, are read-only and hold no credentials |
| 6 | `/swagger-ui.html`; then GitHub Actions (four jobs) and the [deployment guide](deployment.md) | Versioned REST API with RFC 9457 errors; 226 tests on real MySQL, including a browser test; the same WAR verified on an external Tomcat 10.1 |

## Trade-offs worth explaining

- **Monolith vs microservices** ([ADR-01](architecture.md#adr-01-monolith-instead-of-microservices)):
  - one deployable and one transaction boundary suit one team and one database;
  - the modules (`asset`, `workorder`, `maintenance`, …) talk through services, so one could be split
    off later if its scaling or ownership ever required it.
- **Relational integrity:**
  - **Rules the database enforces as well:** CHECK constraints make impossible rows impossible
    (a verified order without a verifier, a cancelled order without a reason); unique keys back up
    idempotency.
  - **Concurrency:** `@Version` optimistic locking gives 409 instead of lost updates.
- **Idempotency** ([ADR-22](architecture.md#adr-22-idempotent-preventive-generation-row-lock-unique-key-advance-in-the-same-commit-phase-4)):
  - preventive orders are generated under a row lock, and the plan advances in the same commit;
  - the unique key `(plan_id, scheduled_for)` is the backstop, so concurrent or repeated runs never
    create duplicates;
  - this is tested with simultaneous requests.
- **Authorization** ([ADR-05](architecture.md#adr-05-authorization-in-depth)): enforced at three levels:
  - URL rules;
  - `@PreAuthorize` on services;
  - object-level checks (a technician only reaches their own orders).
  Tests cover the forbidden paths.
- **Server-side rendering** ([ADR-10](architecture.md#adr-10-server-side-rendering-without-javascript-dependence)):
  - Thymeleaf pages work without JavaScript and allow a strict Content-Security-Policy (`script-src 'self'`);
  - the REST API serves other clients.
  - Trade-off: less interactivity than a SPA, but smaller attack surface and simpler testing.

## Honest gaps to mention if asked
- The PHP/Laravel and Python integrations are small clients of the API, not production tools.
- MSSQL, MongoDB, Vue, Angular and Node are not used.
- Not production-validated: see [deployment.md](deployment.md#production-limitations).
