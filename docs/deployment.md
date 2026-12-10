# Deployment and operations

AssetOps is a single WAR (`target/assetops.war`) that runs in three ways. All three use the same
build artefact and the same MySQL 8.4 schema, which Flyway creates and upgrades on startup.

| Mode | Use | How it was verified |
|---|---|---|
| Docker Compose (`docker compose up --build`) | local demo and development | CI job "Container image and compose config" starts the stack and runs the smoke test |
| Executable WAR (`java -jar assetops.war`) | a VM or container with an embedded Tomcat 10.1 | used by the Docker image; README "Running outside Docker" run by hand |
| External Apache Tomcat 10.1 | servers that already run Tomcat | standalone Tomcat 10.1.63 on Windows 11, and CI job "External Tomcat 10.1 deployment" (official `tomcat:10.1` image on Linux) |

`scripts/smoke-test.sh BASE_URL` checks a running instance over HTTP in 43 steps:
- health and anonymous access;
- CSRF and sign-in for each role, session-cookie attributes and sign-out;
- every main page, and that every link carries the context path;
- role restrictions, reports and the CSV export;
- the error page, and an audited API change.

It needs the `demo` profile and creates one `SMOKE-…` asset, so run it only against demo or test instances.

## External Tomcat 10.1

Requirements: **Tomcat 10.1** (Jakarta EE 10; Tomcat 9 and earlier will not work), **JDK 21**, MySQL 8.4
with an empty database and a user that can create tables in it.

1. **Database.** Create the schema and account (Flyway creates the tables on first start):
   ```sql
   CREATE DATABASE assetops CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
   CREATE USER 'assetops'@'%' IDENTIFIED BY '<strong password>';
   GRANT ALL PRIVILEGES ON assetops.* TO 'assetops'@'%';
   ```
2. **Driver.** Copy `mysql-connector-j-<version>.jar` into `$CATALINA_HOME/lib`. Tomcat, not the
   application, owns the connection pool. The WAR keeps its copy of the driver in `WEB-INF/lib-provided`,
   which only `java -jar` uses, so the JVM never loads two drivers. Get the jar from Maven Central, or run
   `./mvnw dependency:copy-dependencies -DincludeArtifactIds=mysql-connector-j -DoutputDirectory=target/driver`.
3. **Datasource and settings.** Copy [`deploy/tomcat/assetops.xml.example`](../deploy/tomcat/assetops.xml.example)
   to `$CATALINA_BASE/conf/Catalina/localhost/assetops.xml` and replace the `CHANGE-ME` values. It defines:
   - the JNDI pool `jdbc/assetops`, with the UTC connection parameters;
   - `spring.datasource.jndi-name`, so Spring Boot uses that pool instead of creating its own;
   - optionally, the `demo` profile and its password;
   - `SameSite=Lax` for the session cookie.

   The file holds the database password, so make it readable only by the account that runs Tomcat.
4. **Deploy.** Copy `target/assetops.war` to `$CATALINA_BASE/webapps/`. The context file's name sets
   the path: `assetops.xml` serves the app at `/assetops`; name both files `ROOT` to serve it at `/`.
5. **Start and check.** Run `bin/startup.sh` (or `startup.bat`). The log should show
   `Successfully applied 5 migrations` on the first start, then `Started AssetOpsApplication`. Then run:
   ```bash
   DEMO_USER_PASSWORD=... scripts/smoke-test.sh http://localhost:8080/assetops
   ```

To repeat the whole procedure in containers, run `./mvnw package -DskipTests && scripts/tomcat-deploy-check.sh`.
That is what CI runs.

### What differs from the embedded server
Spring Boot's `server.*` properties configure only the **embedded** Tomcat. Under an external Tomcat, the
container's own configuration applies:

| Concern | Embedded (`java -jar`, Docker) | External Tomcat |
|---|---|---|
| Port, connectors, TLS | `server.port`, … | `conf/server.xml` |
| Session timeout | `server.servlet.session.timeout` = 30 min | `conf/web.xml` `<session-timeout>` (Tomcat default 30 min) |
| Cookie `HttpOnly` | application.yml | Tomcat default (on) |
| Cookie `SameSite=Lax` | application.yml | `<CookieProcessor sameSiteCookies="lax"/>` in the context file |
| Cookie `Secure` | `SESSION_COOKIE_SECURE=true` | automatic when the request is HTTPS (directly, or via `RemoteIpValve` behind a proxy) |
| Datasource | `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | JNDI pool in the context file |
| Logs | console; ECS JSON in Docker | `logs/catalina.*.log` (plain text) |

The smoke test checks the cookie attributes in both modes. The application does not depend on the
JVM's time zone: the Windows verification ran Tomcat at UTC+8 and timestamps were still stored in UTC.

## Configuration reference
See the table in the [README](../README.md#configuration). Under an external Tomcat, put any of these
properties in the context file as `<Parameter name="…" value="…"/>`, for example
`assetops.maintenance.scheduler-enabled` = `false` on all but one instance.

## Backup and restore (MySQL)

Everything the application needs is in the `assetops` database. There are no uploaded files.

**Back up** (online and consistent: InnoDB with `--single-transaction`, no table locks):
```bash
docker compose exec -T db sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysqldump -u root \
  --single-transaction --routines --triggers --databases assetops' | gzip > assetops-$(date +%F).sql.gz
```
For a database outside Docker, run the same `mysqldump` options against that server. Keep backups off the
database host, encrypt them (they contain user emails and password hashes), and test a restore regularly.

**Restore** into an empty instance, for example after `docker compose down -v`:
```bash
docker compose up -d --wait db                       # database only; the app must not start first
gunzip -c assetops-YYYY-MM-DD.sql.gz | docker compose exec -T db sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -u root'
docker compose up -d --wait                          # Flyway finds the schema up to date
```
If the application starts on an empty database first, it migrates and seeds it. The dump would still
replace those tables (it contains `DROP TABLE IF EXISTS`), but stop the app before restoring, so no
one writes in the meantime.

**Upgrades.** Flyway migrations only go forward. Take a backup before deploying a version with a new
migration. To roll back the code after a migration has run, restore the backup taken before it.

## Operations

- **Health:** `/actuator/health` (status only for anonymous callers, details for admins), plus
  `/actuator/health/liveness` and `/actuator/health/readiness` for orchestrators. The compose health check
  uses readiness.
- **Logs:** one JSON object per line (ECS format) in Docker; plain text in an external Tomcat. Sign-ins
  and every change are also in the audit log (`/admin/audit`).
- **Scheduler:** the nightly preventive-maintenance job is safe on several instances (ADR-22). To run it
  on one instance only, set `assetops.maintenance.scheduler-enabled=false` on the others.
- **Sessions** are held in memory: users must sign in again after a restart, and several instances
  need sticky sessions or a shared session store.

## Production limitations
This is a portfolio application. It has **not** been validated for production. In particular:
- **TLS:** no TLS termination in the repository. Put a reverse proxy or Tomcat connector with HTTPS in
  front, and set `SESSION_COOKIE_SECURE=true` (embedded) or configure `RemoteIpValve` (external).
- **Not tested:** load, resilience under failure, and penetration testing.
- **Backups:** no backup automation, monitoring or alerting; the commands above are manual.
- **Secrets:** read from environment variables or the Tomcat context file. There is no secret manager
  integration.
- **Sessions:** in-memory, so a single instance unless a shared session store is added.
- **API documentation:** Swagger UI and `/v3/api-docs` are available to signed-in users. Disable them in
  production with `springdoc.api-docs.enabled=false` and `springdoc.swagger-ui.enabled=false`.
