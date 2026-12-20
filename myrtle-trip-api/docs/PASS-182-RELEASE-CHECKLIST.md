# Golf Event Manager — final planned regression gate (Pass 182)

## Scope

This is the local/internal development regression gate, not authorization for
a public production deployment. Passes 174–181 established the core event
lifecycle, score persistence, finalize/correct workflow, team competitions,
handicaps, score history, tournament standings and prize/payout coverage.
Pass 182 adds reset/delete protection, archive/restore, master maintenance,
transactional hole validation, cash distribution and concurrent prize initialization checks.

## Validate the candidate

Use the committed API and UI source exports, including all Pass 182 fixes.

1. In the API project directory (the directory containing `pom.xml`):
   - Select Java 21, not the Java 17 used for other projects.
   - Run `scripts\test-backend.cmd` or select Java 21 and run
     `.\mvnw.cmd clean test`.
   - Expected test count: **236**, with no failures/errors/skips.
2. In the UI repository run `npm run build` and `npm test` (Vitest).
   Run `npm run test:e2e` for the mocked browser smoke suite.
3. Start or restart the API with the `e2e` profile, port 8081, exclusively
   against `myrtle_trip_e2e_test`. Check `/api/e2e/identity` first.
   The real integration suite creates synthetic data; never run it against
   an operational event database.
4. Run `npm run test:e2e:integration` in the UI repository.
   Expected Chromium integration test count: **38**, all passing.
   The runner starts its own Vite server on port 5174.
5. Commit the validated API and UI code separately and export both Git
   commit baselines. Record the test totals and commit IDs together.

## Operational safeguards

- Back up the intended operational database before changing application
  version or schema, and verify the backup can be restored separately.
- Flyway is enabled by default; Hibernate validates rather than creates
  schema objects. Do not change or rerun V001 on an existing database.
  Pass 182 introduces no schema changes.
- Existing databases without Flyway history are baselined at version 1.
  Confirm the database matches the expected schema before starting the
  candidate against it. A Flyway baseline record alone is not proof of
  schema equivalence.
- Leave Flyway clean disabled; keep datasource passwords out of Git,
  exports and logs.
- Shut down the E2E backend when finished. For ordinary local use, select
  the intended normal profile/database and port 8080; check the startup log.
- Do not expose the local API directly to the public internet. Authentication,
  authorization, transport security and hosting configuration have not been
  qualified by this test cycle.

## Scope limitations / next work only if needed

- Automated cases are deterministic local data. They do not validate live
  GHIN retrieval, actual production credentials, external connectivity,
  database restore, printing/email operations or deployment.
- Mixed-gender use of a single dual-rated source tee needs separate
  qualification. The current schema has a unique round/source-tee index
  while initialization attempts to create separate men's and women's
  snapshots if both defaults select the same source tee. In addition,
  tee refresh currently prefers men's rating when a source tee is eligible
  for men. Until this is resolved and qualified, use distinct gender-specific
  tee records for mixed-gender events, and do not switch golfers to a shared
  dual-rated tee. This is an existing limitation, not a Pass 182 regression.
- Once the above local regression gate passes, stop adding tests merely
  to increase counts. Open further development work for reproducible defects,
  new requirements or unqualified operational use cases.
