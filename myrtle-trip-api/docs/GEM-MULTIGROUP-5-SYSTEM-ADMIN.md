# GEM MULTIGROUP-5 — System Administration

Baseline: committed API and UI 20261228-215201. Both group databases remain V011.
System DEV registry advances from V001 to V002. Offline DEV remains unchanged.

## Install and test

Extract the API and UI patches into their respective project roots, overwriting files.
Stop Secure DEV before the one-time V002 setup. No UI dependencies changed.

API:
    .\mvnw.cmd test

UI:
    npm test
    npm run build
    npm run build:secure

API (same project root; Java 21 default path can be overridden with -JavaHome):
    powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\New-GEM-SystemAdminDev.ps1

This backs up only gem_system_dev, runs the dedicated Flyway V002 migration and checks
the original three tables are unchanged. It asks for myrtle_app's existing password,
the postgres password and a separate new gem_dev_registry_writer password. Keep the
backup and passwords local. An existing marked writer password can be reset on rerun.
Do not run the original bootstrap or reprovision the group writer for this milestone.

Install the secure build and launch from the API root:
    powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Install-GEM-SecureUi.ps1 -UiRoot "C:\Devo\GolfTripManager\myrtle-trip-ui"
    powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Start-GEM-SecureDev.ps1

Use the existing Cognito DEV app secret and reader/group writer passwords as before,
plus the newly created registry writer password. Open http://localhost:8082/secure/
and sign in using your existing System Administrator with MFA.

## Focused smoke test

1. Open System Administration on the sidebar. Verify Myrtle Beach is Active and
   your account is active, with the System Administrator and Myrtle Beach Commissioner roles.
2. Edit your own account but verify that Active and System Administrator cannot
   be unchecked. Save a harmless name edit if desired, verify Activity.
3. If testing group status, suspend Myrtle Beach from System Administration.
   The group ceases to appear in the group chooser. System Administration remains
   available even with zero active groups. Activate Myrtle Beach again and open
   it; confirm the completed 2026 event is present. Do not leave it suspended.
4. Optional: create a group if needed for your future tests. It is registry-only
   and remains Provisioning until externally provisioned/configured. No automatic
   database creation is performed. There is intentionally no destructive delete.
5. Optional: invite a second account in the existing DEV Cognito user pool, sign
   in as that user, submit Request GEM access, then sign back in as System
   Administrator and approve with an appropriate Commissioner assignment. Verify
   access with that account; it must not see System Administration. Do not send
   invitations to actual golfers merely for testing.

## Boundaries and remaining work

- Same-origin session, explicit routes and CSRF on mutations; verified MFA and
  current active registry System Administrator required for every admin action.
- Invitation-only Cognito remains the identity provider. Access requests are
  bound to verified issuer and subject; display email is not an authorization key.
- Registry-only writes through a dedicated restricted writer, not group JPA or
  group writers. Group scopes still use the existing reader/physical identity.
- No changes to ordinary offline DEV, PROD data, group DB migrations, Cognito
  configuration, or AWS infrastructure. No automatic database provisioning or
  Cognito invitation sending in GEM yet. New group database mapping must be
  provisioned externally and included in the runtime configuration. The local
  secure DEV launcher is deliberately limited to the configured Myrtle Beach DB.
- V002 for the AWS system registry will be applied in the AWS deployment phase,
  not by starting an ordinary group API.
- Full Maven/Vitest/build and live PostgreSQL/Cognito verification are performed
  locally. Source-level Java syntax and isolated JDBC service compilation were
  checked during patch preparation; runtime suites were not executed here.

Suggested commit messages after verification:
API: MULTIGROUP-5: Add MFA-protected system registry administration and audit
UI: MULTIGROUP-5: Add system administration groups, users and access requests
