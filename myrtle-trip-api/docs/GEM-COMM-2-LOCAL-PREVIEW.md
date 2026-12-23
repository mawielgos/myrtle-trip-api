# GEM COMM-2 — Participant tee sheets, results and standings

Apply the API and UI changed-file packages together on the committed COMM-1 baseline.
Restart the API so Flyway applies V003. Back up the development database as usual;
do not edit the prior migration files. The migration leaves existing links and
schedules intact. Their new sections remain empty until you republish.

## What publication includes

- Schedule: configured planned rounds, with actual created round dates, course
  and competition names taking precedence.
- Tee Sheets: saved groups, tee times, starting holes, display names, tees,
  course and playing handicaps and team names when assigned. A tee sheet must
  pass round readiness and contain saved tee times and starting holes for all
  its groups. Publishing does not create or edit groups or refresh handicaps.
- Results: finalized round competition placements, team members or individual
  names, gross or net totals as appropriate, and positive stored round winnings.
  Detailed hole-by-hole score grids are not part of this phase.
- Standings: enabled tournament competitions, calculated by the existing
  standings service using finalized eligible rounds. Winnings remain hidden
  until the existing leaderboard-final rule is satisfied.

Publish or republish in Communications after all edits and calculations are
saved. Publication replaces a single event snapshot transactionally and keeps
the shared link. Scores, tee changes, corrections and updated prizes do not
appear until the organizer republishes. Replace Link preserves the snapshot;
Disable Link revokes access. All participant information is read-only.

## Suggested local checks

1. Open Communications on V1.2 Torture Test Event. Republish, then Open Preview.
2. Check Round 1 Results, including its tied teams and prizes. Check the
   current-round tee sheet (after saving complete groups and times). Round 2
   results should not appear until it is finalized and republished.
3. Check the tournament standings through the completed round. Winnings should
   remain blank until the standings are final.
4. Republish completed Myrtle Beach; compare the participant results, prize
   money and final leaderboard against the GEM administrator pages.
5. Check the preview on narrow and tablet viewports. Refresh preserves the
   selected section; changing the shared link starts at Schedule.

## Test and deployment notes

Run the Maven unit tests, UI build and Vitest suite, and the full Playwright
integration suite against the dedicated e2e database. The existing tournament
scenario now verifies draft exclusion, snapshot stability, corrected results,
payouts, phone-width rendering and all new sections. The original link access
test still verifies isolation and revocation.

The public snapshot deliberately omits internal IDs, emails, phone numbers,
GHIN numbers, handicap histories, and payout payment status. Anyone with the
link can see published golfer names, handicaps, scores and winnings. Do not
distribute the localhost link or expose the unauthenticated administrator API.
The security/deployment restrictions from COMM-1 still apply. No hosting or
email changes are included.
