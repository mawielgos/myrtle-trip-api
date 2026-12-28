# GEM MULTIGROUP-2A — Isolated group database routing

Baseline: committed API `14e721367572e8e42ca44637ca97c53a2b22bf47`
(`gem-api-20261228-113924.zip`). API-only, additive files. No UI, ordinary API
configuration, existing Flyway migrations, DEV registry or business logic changes.

## Scope and safeguards

- `GroupDatabaseRouter` is a standalone component, not a Spring bean, route,
  filter or authentication implementation. Only trusted server-side callers
  may supply an externally verified issuer/subject. There is no HTTP entry
  point or production authentication bypass.
- Before a tenant operation, one central registry query checks a named,
  active identity, ACTIVE selected group, System Administrator privilege or
  Commissioner assignment, and its trusted opaque connection reference.
  Unknown/absent group, inactive user, suspended group, absent authorization,
  missing/mismatched connection mapping and database errors fail closed.
- The registry mapping must match an explicitly configured pool's group UUID
  and database name. Every borrowed physical connection must return the
  expected PostgreSQL database name and exactly one matching group identity
  UUID before any tenant work. No default datasource, client-provided JDBC URL,
  fallback or inherited group context.
- Each operation has one explicit JDBC transaction, commits on success, and
  rolls back on failure. It returns the connection and clears the operation
  guard on exit; nested group operations are rejected. This is trusted JDBC
  work, not an ORM integration: callbacks must not retain connections, manage
  their own transactions or launch async work with them. Registry permission
  is checked at operation start; revocation does not cancel an in-flight
  transaction. The future authenticated/JPA integration must preserve these
  boundaries and separately scope background work.
- Existing group Flyway **V010** and system Flyway **V001** remain unchanged.
  The fixture-only marker table `public.gem_group_identity` is deliberately not
  in regular migrations yet. When we integrate routing, V011 will create the
  marker and group provisioning will set the unique UUID separately.
- No personal data is cloned. The only users and group records in the new
  registry are synthetic. The script uses three unique local test owner
  logins and denies PUBLIC access to the three test databases. The owners
  are allowed to migrate and deliberately alter their fixture marker to test
  rejection. Production will use separate provisioning/owner and restricted
  runtime credentials (tenant runtime roles must not alter the marker).
  No production role/ACL changes are made.

## Test databases (local only)

| Database | Owner/login | Schema |
|---|---|---|
| gem_system_e2e_test | gem_routing_system_owner | System V001 |
| gem_routing_a_test | gem_routing_a_owner | Group V010 + fixture marker |
| gem_routing_b_test | gem_routing_b_owner | Group V010 + fixture marker |

These names are fixed; the script supports only an explicit local PostgreSQL
port and checks owner and role conflicts before any writes. The test registry
has no connection to `gem_system_dev`. The ordinary E2E database
`myrtle_trip_e2e_test` is not used. The two group databases each have a
synthetic player ID 1 and event ID 1 with different names.

## Run

Extract the patch to the API project folder containing `pom.xml` and
`mvnw.cmd`. Use Java 21. From that directory:

```powershell
.\mvnw.cmd "-Dtest=GroupDatabaseRouterTest,RoutingIsolationCheckTest" test
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Test-GEM-GroupRouting.ps1
```

Expect 25 focused unit tests. The verification script asks for confirmation
(`VERIFY GROUP ROUTING`) and the normal local PostgreSQL administrative
password (default user `postgres`; not the application password). It generates
random passwords for the three *test-only* logins and supplies them to the
standalone Maven main in temporary environment variables, restored on exit.
No password is written to project files. The normal Spring Boot app is not
started. Do not run two verifications concurrently.

The verification:

1. Confirms target DB/user identity and all six wrong-test-database login
   attempts are rejected; applies the original Flyway migrations to the
   appropriate test DBs.
2. Seeds two synthetic ACTIVE groups, four synthetic identities (including
   an inactive user and an admin who is also a Commissioner in both groups)
   and five Commissioner assignments.
3. Reads both overlapping IDs using authorized users and the System Admin.
   Rejects cross-group access, wrong issuer, unknown, inactive or unselected
   users/groups, missing/mismatched mappings and incorrect physical DB/UUID.
4. Commits an Alpha event change and proves Bravo is unchanged, restores Alpha,
   then proves rollback and reuse after a forbidden nested operation.
5. Rechecks group suspension, user deactivation and assignment revocation;
   restores fixtures and verifies no pooled connection remains checked out.

Expected final lines:

```text
Verified all three pools returned every borrowed connection.
MULTIGROUP-2A VERIFIED: overlapping player/event IDs, isolated reads and writes, transaction rollback,
explicit selection, issuer/subject, Commissioner restrictions, System Admin access,
suspended/disabled/revoked access, missing/mismatched mappings and database identity.
Synthetic registry V001 and both group schemas V010 retained. Identity marker is test-only.
No ordinary application, DEV, PROD, existing E2E database or DEV registry was accessed.
BUILD SUCCESS
```

The three test databases remain available for further work. A rerun rotates
only the dedicated test owner passwords and checks the expected fixtures
before using them. If a conflicting name/role, unexpected seed state or
partial setup is detected, stop and send the console error; do not drop or
overwrite databases. Never run this against an AWS server.

Before commit, run `.\mvnw.cmd test` (369 prior + 25 = 394 expected).
No UI or ordinary Playwright rerun is required for this isolated addition.

## Next milestone

MULTIGROUP-2B: decide and implement tenant marker migration/provisioning
and authenticated routing integration, including transaction/JPA startup and
request binding. Keep ordinary single-group mode and existing integration
tests intact during development. No publicly accessible multi-group API until
real authentication/authorization is wired and tested. Apply the same
reviewed group migration to DEV and PROD after verification; never synchronize
test data into PROD.

Local task workspace validation: compiled the routing class using Java 21;
checked standalone verification source with compile-only Flyway/Hikari
dependency stubs (not a real dependency build). Actual Maven, PostgreSQL and
Windows PowerShell execution must be done locally. No live DB verification
has been performed here.
