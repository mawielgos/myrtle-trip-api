# GEM MULTIGROUP-2B — V011 group identity and Spring transaction routing

Baseline: committed API `2015a08a3a6e25dc41cbfedc7ab5222846a2fa65`
(`gem-api-20261228-124215.zip`), 394 passing API tests and the successful
MULTIGROUP-2A live routing isolation check.

## Scope

- Add tenant Flyway migration V011. It creates the singleton
  `public.gem_group_identity` table with a non-null UUID and no seeded row.
  The system history remains V001. No group UUID is hardcoded in the migration.
  Ordinary single-group mode can use the empty table. Routed access cannot.
- `GroupDatabaseIdentity.provision` is a provisioning-owner operation with an
  explicit transaction, expected DB and group UUID. It locks the marker table,
  inserts only if absent, verifies the result, and rejects replacement
  identities. It never updates or deletes an existing marker.
- The existing routing authorization and the new `ScopedGroupDataSource`
  share the same no-nesting guard. This provides a Spring-compatible JDBC
  datasource that borrows only a registry-authorized and identity-verified
  connection. No default group or client-supplied credentials. An explicit
  scope is opened before Spring starts a transaction/persistence context, and
  always cleared. Existing Spring resources or transaction at scope entry are
  rejected so a bound EntityManager/connection cannot bypass group selection.
  The scope is not inherited by worker threads. Spring, not the router,
  owns commit/rollback in this path.
- The standalone verification exercises a real Hibernate persistence unit
  using GEM's actual entity mappings and PlayerRepository/TripRepository.
  It also uses JdbcTemplate on the exact same scoped datasource and a
  JpaTransactionManager with explicit TransactionTemplate boundaries.
  Hibernate bootstrap uses no JDBC metadata lookup or default connection
  (explicit dialect, no schema DDL, query cache and second-level cache off).
  The two test group DBs are independently migrated/Flyway-validated first.
  This exercise is not per-tenant Hibernate schema validation for production;
  normal GEM's existing validation is unchanged.
- No changes to ordinary application's configuration, services, HTTP endpoints,
  UI or authentication. The new scoped datasource is **not** an automatically
  registered Spring bean. It is exercised only by the guarded standalone
  verification. No synthetic sign-in or external request-routing path exists.
  The previous JDBC routing test is also retained.

When authentication is wired in MULTIGROUP-3, only a verified server-side
identity and explicit authorized group may enter this scope. The actual
routed application must establish scope before *any* persistence context,
disable Open EntityManager in View/shared caches in routed mode, validate
each tenant's schema separately, and use distinct restricted runtime roles
with SELECT-only marker access (not the test fixture owner credentials).
Callbacks are trusted synchronous code; no returning connections/lazy
entities, retaining resources or using a group scope for async tasks. Registry
authorization is evaluated at the operation boundary (not continuous
revocation of an in-flight transaction). No publicly accessible multi-group
application until authentication and isolation are verified.

## Local verification

**Stop the normal API before extracting this patch. Do not restart it yet.**
Ordinary startup automatically applies Flyway migrations, so first test V011
only on the isolated routing fixture databases.

Extract into the API project containing pom.xml and mvnw.cmd, use Java 21,
then:

```powershell
.\mvnw.cmd "-Dtest=GroupDatabaseRouterTest,GroupDatabaseIdentityTest,RoutingIsolationCheckTest" test
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Test-GEM-GroupRouting.ps1
```

Expected: **40 focused tests** (25 prior plus 15 new). The existing standalone
script asks for VERIFY GROUP ROUTING and your local postgres password; it
rotates the dedicated fixture-owner passwords just as in MULTIGROUP-2A.
It connects only to the three known synthetic test databases (and the
PostgreSQL maintenance DB for fixture/role checks).

The two V010 routing fixture databases contain the *old 2A test-only marker*
created outside Flyway. For these exact fixture targets only, the check verifies
that marker's UUID and the expected synthetic player/event rows before
dropping ONLY the old fixture marker table. V011 then creates the tracked
table. The same previously verified UUID is provisioned, retaining the
synthetic business rows. If a migration fails after removing the old fixture
marker, the next run can resume after verifying the synthetic rows; no real
group table or database is dropped. A fresh test DB migrates normally.
An unexpected legacy table in a real ordinary group DB is not silently
adopted by V011.

Expected tail (in addition to the original 2A checks):

```text
Verified V011 marker provisioning is idempotent and rejects replacement UUIDs.
Verified Spring JPA repositories and JDBC: same transaction, commit, rollback,
sequential and concurrent group isolation, denied nested/unscoped access, no default datasource.
Verified all three pools returned every borrowed connection.
MULTIGROUP-2A VERIFIED: ...
MULTIGROUP-2B VERIFIED: V011 identity and scoped Spring JPA/JDBC transactions.
Synthetic registry V001 and both group schemas V011 retained.
No ordinary application, DEV, PROD, existing E2E database or DEV registry was accessed.
BUILD SUCCESS
```

Verify:
- no unscoped connection or unscoped JPA transaction can start;
- overlapping player/event ID 1 reads correctly in both groups on the same
  thread and in concurrent Spring transactions;
- JPA flush visible through JDBC inside the same transaction, committed
  change visible only in the selected group, both JPA/JDBC writes rollback
  on exception;
- nested group selection is rejected, scope is cleared and pools have no
  checked-out connections on completion;
- all the original 2A access/identity tests remain green.

Run full regression before commit:

```powershell
.\mvnw.cmd test
```

Expected **409 tests passed**. No UI change. Leave the normal API stopped
until the next controlled database step.

## Post-commit controlled migration

After the isolated V011 validation and API commit, migrate and provision
the local DEV/PROD group databases together using the committed migration,
with verified backups, explicit target checks and the same Myrtle Beach
group UUID already recorded in `gem_system_dev`:
`ee3846bb-5b7f-4988-bc87-bb071b728424`. The two database copies represent the
same logical group in different environments. Do not copy synthetic test
identities or data. Keep the ordinary E2E DB separate and apply the migration
to it before running its targeted regression. The real group must remain
PROVISIONING until runtime access, authentication and group/user assignment
are ready. This patch does not run that production/DEV migration or
provisioning; supply the controlled migration instructions after green tests
and commit. Never copy the DEV test database back to PROD.

## Validation in task workspace

The pure Java router and marker provisioner compiled using JDK 21. All new
main Java sources were syntax-checked using temporary compile-only dependency
stubs; the stubs are NOT in the patch. Maven, real Spring/Hibernate/Flyway
dependency compilation, PowerShell and PostgreSQL are not executable in the
task workspace; actual unit and standalone database verification are required
on the local development machine.
