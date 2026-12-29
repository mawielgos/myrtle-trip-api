# MULTIGROUP-4 — shared authenticated GEM administration

Baseline: committed API/UI 20261228-210546. Local group DBs V011, system DEV
registry V001. **DEV only**; not a production deployment. No Flyway migration.

## Scope

- Same existing Events, Course Master, Player Master, event setup, scheduling,
  handicap history, group/team setup, scoring, correction, prizes and reports.
  The secure entry renders the ordinary routes and dialogs via a HashRouter.
  Existing offline profile and BrowserRouter remain available.
- The same explicit 103 method/path allowlist controls both Spring authorization
  and authenticated group scope. No broad /api/** grant. Each group's actual
  database identity and registry authorization are checked using the existing
  scoped routing boundary. Local runtime still maps only Myrtle Beach.
- CSRF remains enabled for writes; same-origin session cookies, no provider
  tokens in browser storage. The business Axios instance is pinned to a single
  authorized group for the life of the document. Switching groups requires full
  navigation; revoked access aborts/blocks old requests and unmounts pages.
  A save already accepted by the server may finish; it is never retried against
  another group. Cross-origin group requests are denied.
- Dedicated local writer gem_dev_myrtle_writer: SELECT/INSERT/UPDATE/DELETE
  on the 39 V011 business tables, sequence USAGE, SELECT-only schema history
  and group identity. Registry remains gem_dev_registry_reader, SELECT-only.
  Bootstrap checks role flags, membership, identity, schema version/privileges.
  No ordinary datasource fallback, shared JPA caches, or OSIV. Fetch joins
  supply round/trip details for two controller correction/participation guards.
- Deferred: public participant links and Communications (participant publication,
  email preview/delivery/history); legacy standalone GHIN imports. The normal
  event GHIN baseline and pasted score-history workflows stay available.
  System Administrator group/Commissioner management and AWS deployment are
  later milestones. No change to historical scores, awards, or cash paid.

## One regression run

Stop the previous secure server. Extract API ZIP into Maven project root
and UI ZIP into the UI project root, overwriting matching files.

API (existing Java 21 settings):
```powershell
.\mvnw.cmd test
```

UI:
```powershell
npm test -- --testTimeout=15000
npm run build
npm run build:secure
```

New coverage includes exact administrative route/method constraints, real
session CSRF header on a mutation, missing/invalid CSRF, group boundary,
cross-origin denial, excluded routes, gate/selection/revocation and immutable
group transport. Full Maven/Vitest/build require the local installed toolchain.

## Provision and launch (after green tests)

Run in API Maven root, once:
```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\New-GEM-SecureDevWriter.ps1
```

Type PROVISION GEM DEV WRITER when prompted. Enter local postgres password,
then choose a separate password for the new writer (twice). Do not supply
or upload passwords in chat. The script checks the exact DEV DB marker,
39 business tables and V011 history. It creates/resets only the marked writer
role and grants local DEV privileges. It does not touch PROD, the registry,
or existing reader/offline credentials. The old group reader can remain.

Install the new secure build and start:
```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Install-GEM-SecureUi.ps1 -UiRoot "C:\Devo\GolfTripManager\myrtle-trip-ui"
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Start-GEM-SecureDev.ps1
```

Use the existing Cognito client secret and registry reader password at the
first prompts; use the new writer password for the group prompt.
Java and Cognito nonsecret defaults are unchanged.

## Live acceptance

Open http://localhost:8082/secure/ (not the Vite URL). Sign in with Cognito
and MFA. Confirm the normal Events/Course Master/Player Master navigation
and the group/account header. Open the completed 2026 event, view its round
results, tournament standings and winnings; **do not change this historical
event**. Create a temporary planning event with a unique name such as
"Secure DEV Test", using existing golfers if required. Save, open/edit, reload,
then delete the temporary event while still uninitialized. This exercises a
real authenticated write/read/delete on the scoped DEV database. Course/Player
Master should open without exposing internal IDs. Sign out and verify that
refresh/back cannot open group data. Restart offline DEV from STS when desired
and use the existing Vite entry without login.

No more database upgrades or routing rehearsals are required for this
milestone. Commit only after the regression run and live checks succeed.
