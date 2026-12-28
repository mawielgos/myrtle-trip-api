# GEM MULTIGROUP-1 — System registry foundation

## Accepted architecture

One released GEM API/UI, one central registry database, and a separate PostgreSQL database for each group. The System Administrator may also be a Commissioner for any number of groups; a group may have multiple Commissioners. No shared admin passwords. Participants use existing revocable read-only event links. The database layout alone is **not** authorization.

## Database environments

| Purpose | System registry | First group's event database |
|---|---|---|
| Local DEV | gem_system_dev | myrtle_trip |
| Local PROD candidate | gem_system (planned, not created here) | myrtle_trip_prod |
| Integration tests | gem_system_e2e_test (planned) | existing myrtle_trip_e2e_test plus a second isolated test-group DB in MULTIGROUP-2/5 |

First group: `Myrtle Beach` (display name), slug `myrtle-beach`, stable UUID `ee3846bb-5b7f-4988-bc87-bb071b728424`. Label can later be edited; slug and UUID are stable for group identity and participant URLs. Normal DEV retains its existing database name. Do not clone personal data into other groups.

## Registry (system Flyway V001)

- `gem_group`: immutable group UUID and slug, descriptive name, status (PROVISIONING, ACTIVE, SUSPENDED), opaque connection/secret reference, expected database name. Unique identity and mapping; a group cannot become ACTIVE without a mapping. A mapping by itself does not grant permission or prove tenant identity.
- `gem_admin_user`: stable application admin UUID, external identity issuer + subject (unique), optional descriptive email and display name, active flag, System Administrator flag. No password or login token in the registry. Do not authorize by email alone.
- `gem_group_commissioner`: unique group/admin assignment with the assigning admin and timestamp. One user can be both System Administrator and a Commissioner of several groups. Multiple Commissioners can belong to one group. Identity and group deletions restricted; disable/suspend rather than destroy audit relationships.

Flyway locations and histories are independent:

- Existing group data: `classpath:db/migration` / `flyway_schema_history` (V010 unchanged; next V011).
- System registry: `classpath:db/system-migration` / `flyway_system_schema_history` (V001).
- No baseline-on-migrate, no clean, no automatic migrations from participant traffic. The first system DEV bootstrap is deliberately local-only, not in ordinary app startup. No production system DB changes in this patch.

## Approved access policy and future implementation

System Administrator manages group lifecycle and assignments and may enter an explicitly selected group for support/operations; group access uses the selected validated group and audit actor, not a global unscoped data query. Explicit Commissioner assignments also supported for the System Administrator. Commissioners can administer only ACTIVE assigned groups. An inactive admin or suspended group cannot use group operations. Participant link is group/event specific, read-only; no admin rights.

MULTIGROUP-2: authenticated group context is validated before any tenant transaction. Reject absent/unknown/unauthorized group selection; no default/fallback database. Tenant routing must not use user-provided JDBC URLs/credentials or trust browser group IDs as proof of access. Use dedicated tenant connection pools/DB roles, fixed mappings from trusted registry/config, and a per-group identity marker verified when opening a datasource. No cross-group transaction, including lazy-load/async requests. Add a group identity table through tenant V011 only when wiring routing, and provision the UUID separately per group; never hardcode the same UUID in a migration for all groups.

MULTIGROUP-3: managed authentication, issuer/subject validation, named roles, no self-registration as administrator, safe initial System Administrator enrollment. Couple routing to authentication before any non-local exposure. Separate test-only fixtures and no production bypass. Group-specific participant URL (e.g. /participant/myrtle-beach#token) identifies the routing candidate; event token still must be validated in that group's DB. Public access remains limited to the published snapshot, with read-only DB permissions; don't give a participant token administrative authority.

MULTIGROUP-4: system dashboard and group selection; safe group provisioning and migration tracking; separate audit actor and selected group in logs. Keep group's current business logic and master data independent.

MULTIGROUP-5: deterministic two-group isolation test, including overlapping numeric event/player IDs, unauthorized group switching, participants attempting wrong-group tokens, connection-pool cleanup, async/background operations, disabled account/group, and administrative mutation boundaries. Validate the actual AWS deployment separately.

System migrations and tenant migrations are both committed before application to the matching local PROD databases. A group registry DB and tenant DB must never be mistaken for one another. No DEV test users/events go into PROD or new group databases.

## Run this first milestone (local DEV only)

Apply this API-only patch at the API project root. Select Java 21. No UI files changed.
From the API project directory:

```powershell
.\mvnw.cmd "-Dtest=SystemRegistryBootstrapTest" test
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\New-GEM-SystemDev.ps1
```

The script creates `gem_system_dev` if absent (owner myrtle_app), calls the existing Maven plugin with an explicit standalone bootstrap main, applies and validates system Flyway V001, and registers the first group as PROVISIONING. The normal API is not started. A temporary SQL constraint exercise proves multiple assignments, additive roles and relevant uniqueness/FK/check constraints; it rolls all synthetic rows back. No administrator account, permission bypass or actual database routing is created. Neither of the existing myrtle_trip databases is connected to, and normal Spring Boot packaging/run still uses the existing application main. Rerunning the bootstrap on the same initial registry is safe; it refuses to overwrite a different registry or one with real administrative identities.

Expected: system version 001; one provisioning group; zero admin users and Commissioner assignments. Existing group DEV/PROD remain at V010. Report the console output. This is foundational infrastructure, not public access security or provisioning of AWS.

Validation in this workspace is source/syntax review only; local Maven/PostgreSQL execution is required to verify actual dependencies, Flyway and SQL behavior.
