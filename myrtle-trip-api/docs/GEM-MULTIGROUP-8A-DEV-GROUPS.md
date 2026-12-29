# MULTIGROUP-8A — New DEV groups from System Administration

Baseline: committed API/UI 20261229-094513. System V002, groups V011.

## Scope

- One Spring Boot runtime and ordinary Vite npm run dev as before.
- New, empty isolated DEV databases are prepared once per slot, not created
  by a web server operating with PostgreSQL administrator rights.
- Add Group automatically claims the first available configured empty slot
  in the existing serialized system-registry transaction. Naming, UUID,
  database credentials and connection reference are never accepted from HTTP.
  Activation is a separate explicit System Administration action.
- Individual slots have dedicated writer and read-only participant credentials.
  They cannot change Flyway history or the marker. No shared business tables,
  no default datasource, no search across databases by participant token.
  The new database revokes PUBLIC database access. Existing database ACLs
  are not changed: existing PostgreSQL PUBLIC CONNECT grants may still permit
  connection attempts by other roles, but no cross-group table grants are added.
- Existing registry writer gains INSERT permission on two mapping columns,
  not UPDATE. Existing group mappings stay immutable through the API.
  No Flyway changes; no data or credential changes in either Myrtle database.
- Existing placeholder groups without a database remain Provisioning; this
  milestone does not repurpose their identities or add deletion/recycling.
- Secure DEV only. Offline DEV is unchanged and continues to use myrtle_trip.
  Cognito invitations and AWS production provisioning are subsequent work.

## Apply

Extract API and UI ZIPs into their respective project roots (full replacements
with paths relative to the project root). Stop the Secure DEV Spring Boot app.
Run the tests:

    .\mvnw.cmd test

    npm test
    npm run build

From the API project root, use PowerShell:

    powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\New-GEM-DevGroupSlot.ps1

The script offers only slots 1–8 (default 1), uses 127.0.0.1:5432 and requires
the explicit confirmation phrase and local postgres password. Choose distinct
new passwords for the writer and reader when prompted. It creates only NEW
slot database and role names, runs V001–V011 through a temporary dedicated
owner login, grants narrow runtime rights, disables the owner login, and
grants the registry writer permission to INSERT initial mapping columns.
No passwords stored in project files. An existing slot/role is a hard stop;
do not rerun failed partial setup or drop objects without review.

The script defaults to the Java 21 path used by previous GEM scripts; use
-JavaHome if required. Optional -PgBin supplies the PostgreSQL bin directory.

## STS

In the existing Secure DEV launch (gem-secure-dev), leave all existing settings
unchanged and add:

    GEM_DEV_GROUP_SLOTS=1
    GEM_DEV_SLOT_1_WRITER_PASSWORD=<new slot writer password>
    GEM_DEV_SLOT_1_READER_PASSWORD=<new slot reader password>

No extra server, Maven runtime, UI build or Vite command. Start the normal STS
Secure DEV launch. Keep the slots and their secrets configured once allocated.
To add further slots, repeat preparation for a new slot number (-Slot 2 etc.)
and include it in the comma-separated list. Never reuse an allocated slot.
Do not keep a PostgreSQL owner password or postgres password in STS.

## Focused verification

1. Open System Administration; Myrtle Beach remains Active with its existing
   data, and the Groups tab shows one unused DEV database.
2. Add Group: Display name "GEM Test Group", slug "gem-test-group". Save.
   Verify status Provisioning and Database configured, and the available count
   drops to zero. Activate. Open Group.
3. Events, Course Master and Player Master are empty for the new group.
   Create one synthetic player or one test event in the new group. Switch to
   Myrtle Beach and confirm that synthetic record is absent and the completed
   2026 event remains. Switch back and confirm the test record persists.
4. Suspend the new group, verify it is no longer selectable, reactivate, and
   verify its test record is retained. Leave Myrtle Beach active.
5. Verify Secure DEV still captures, never sends, email. Participant links
   use the authorized group slug. Existing Myrtle participant links still work.
   A token paired with a different group slug must not return Myrtle data.

No need to redo the historical scoring rehearsals. The existing automated
suites and these focused local tests are the gate. The patch was syntax
checked here; full Maven/Vitest, Windows PowerShell and real PostgreSQL
execution require the local environment.

Suggested commit messages after verification:
API: MULTIGROUP-8A: Allocate isolated DEV group databases and route group-specific communication
UI: MULTIGROUP-8A: Create and activate groups with verified database capacity
