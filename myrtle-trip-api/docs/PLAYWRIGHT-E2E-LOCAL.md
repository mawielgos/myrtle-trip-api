# Local Playwright E2E backend

The normal DEV Spring profile and database are unchanged. The E2E API is isolated on port 8081, using a separate database on the same local PostgreSQL server.

## One-time database creation

Connect using pgAdmin or psql as a PostgreSQL administrator. The role `myrtle_app` is the default application user in `application.yml`. If your actual application role is different, change `OWNER` and `MYRTLE_E2E_DB_USERNAME` accordingly.

```sql
CREATE DATABASE myrtle_trip_e2e_test OWNER myrtle_app;
```

Do **not** copy DEV tables/data. Creating a fresh database lets Flyway execute `V001__baseline.sql`. Its existing settings keep Flyway `clean` disabled and Hibernate schema validation enabled.

## Start backend in PowerShell

From the directory that contains `pom.xml` and `mvnw.cmd` (the inner API project directory):

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.10'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
.\mvnw.cmd -version
$env:MYRTLE_E2E_DB_PASSWORD = '<your local app role password>'
$env:SPRING_PROFILES_ACTIVE = 'e2e'
.\mvnw.cmd spring-boot:run
```

Use an STS run configuration with `spring.profiles.active=e2e` and environment variable `MYRTLE_E2E_DB_PASSWORD` if preferred. Do not commit credentials. The API should start on port 8081. Verify the startup logs show `myrtle_trip_e2e_test` and that Flyway migrated the fresh schema. Stop if anything unexpected is logged.

If your local PostgreSQL instance is not on port 5432, adjust the profile and safeguard together; do not disable the safeguard.

## Safety behavior

When the `e2e` profile is active, startup fails **before Flyway** if the effective datasource URL is not the exact local E2E database or if the backend port differs from 8081. A URL override to the DEV database will therefore be rejected. Never point the database-backed browser tests at DEV or production.

## Run the browser tests

With the E2E backend running, verify its identity before testing:

```powershell
Invoke-RestMethod http://127.0.0.1:8081/api/e2e/identity
```

The response must identify profile `e2e` and database `myrtle_trip_e2e_test`.
In a separate PowerShell window inside the UI repository, run:

```powershell
npm run test:e2e:integration
```

The integration runner owns the UI server on port 5174 and proxies exclusively
to port 8081. Each integration spec checks backend identity before making test
writes. The separate mocked smoke suite is run with `npm run test:e2e`.
See [PASS-182-RELEASE-CHECKLIST.md](PASS-182-RELEASE-CHECKLIST.md).
