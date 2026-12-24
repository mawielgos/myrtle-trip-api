# SCORING-1: Event DB score history policy

## Business rule

For a new or uninitialized event, the event's handicap method determines the scoring history:

- Frozen GHIN: use the event-specific frozen starting Index.
- GHIN History: use the event's GHIN-style baseline and finalized earlier event rounds; apply the existing 20-score counting table.
- GHIN History + DB Score History: golfers with a GHIN number or GHIN method use GHIN History. Other golfers use their valid DB-history scores, event-specific manually supplied/imported baseline scores, and finalized earlier rounds of this event, ordered by score date descending and ID descending.

The event administrator sets most recent DB scores (N, default 6) and lowest differentials to use (M, default 3). Validation: 1 <= M <= N <= 100. A window contains up to N valid scores, with no same-day or future scores. With fewer than N scores, use max(1, floor(available * M / N)); no index if no valid scores. Average counting differentials to one decimal, HALF_UP, consistent with GEM's existing rounding. A pending handicap card includes same-day scores for informational purposes, not for actual scoring that day.

The existing Manual Score History workflow stores event-specific manual and manually imported prior DB scores under GHIN_FROZEN. For a golfer without GHIN, they are treated as DB baseline entries. Only prior-event rounds explicitly imported through that workflow are part of a new event's baseline; unrelated TRIP_ROUND entries are not pulled automatically. Existing legacy DB_HISTORY_FROZEN rows are also eligible. The organizer should not import a duplicate of an existing frozen baseline score. The old records do not contain a reliable common source-score ID for identifying duplicates across these paths.

## Migration and compatibility

V007 adds two nullable configuration columns. Uninitialized planning events receive 6/3, as do newly created events. Started, initialized, and completed events retain nulls, identifying their former combined scoring calculation. No handicap, scorecard, result, or payout is recalculated by the migration. Their historical handicap cards now use the same legacy calculation as scoring, even when it differs from the former card-specific 6/3 calculation. The settings are locked with the existing event setup lock.

A legacy event reset to planning without scoring is still legacy until its setup is saved with a new policy. For audit validation against the new policy, use a newly created test event rather than modifying completed trip 9 or in-progress trip 22.

This change does not certify or implement official WHS/GHIN index calculation; the existing reduced GHIN-history counting table and rounding are unchanged. It does not address the separate audit items involving historical winner metadata, stale future-round handicap snapshots, or WD/ghost eligibility.

## Regression tests

Unit tests cover chronological score selection, reduced windows, custom settings, source routing, no same-day/future scores, excluded manual-review differentials, retained legacy policy, validation, and persisted values. UI tests cover defaults, custom values, locking and legacy display. An integration test in event-handicap-history.integration.spec.ts exercises custom 5/3 DB history with a finalized event round and matching scorecard/handicap card indexes.

From the backend Maven project folder:

    .\mvnw.cmd test

From the UI project folder:

    npm run build
    npm test
    npm run test:e2e:integration -- e2e/event-handicap-history.integration.spec.ts

The source-only selection harness passed 604 checks in the build workspace, including shuffled histories, representative windows, exclusions and legacy history. The full application dependency caches are not available in this workspace; execute the application suites in the normal development environment before committing.
