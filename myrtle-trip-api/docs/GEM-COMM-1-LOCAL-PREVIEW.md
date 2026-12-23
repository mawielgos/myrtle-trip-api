# GEM COMM-1 — Participant portal shared-link preview

For the expanded COMM-2 workflow, see [GEM-COMM-2-LOCAL-PREVIEW.md](GEM-COMM-2-LOCAL-PREVIEW.md). This document describes the original COMM-1 release.

## Local workflow
1. Restart the API so Flyway applies V002. Back up the local database before schema updates as usual; leave V001 unchanged.
2. Open an event and choose Communications. A new event does not have an accessible portal.
3. Publish Event Information. This explicitly publishes a snapshot of the event name, dates and configured planned rounds. The participant page is read-only, outside the administrator navigation. No player records, contact information, scores or financial data appear in this phase.
4. Use Open Preview or copy the link into another browser. Republish updates the snapshot without changing the link. Replace Link creates a new link without republishing; Disable Link revokes it. Publishing after disabling creates a different link.
5. Archiving temporarily suspends access; restoring the event restores access if its link was not explicitly disabled. Deleting an unused event also removes its portal record and snapshots.

## Local preview, not public deployment
GEM's current administrator API is not authenticated. Do not expose the existing API or development server to the internet, and do not send local links to participants. The displayed link uses the current browser origin. A local preview can be tested on the same computer; a LAN preview requires an intentionally configured private LAN host.

The participant endpoint uses a 32-byte random bearer capability in the URL fragment. The fragment is not part of the HTTP request URL; the participant UI sends the token in X-Event-Access-Token. Anyone who possesses the link can read published data, and can forward it. Revocation takes effect on the next request (already viewed or copied information cannot be recalled). No token is returned by the participant endpoint. The published data and token management responses are no-store.

For later deployment, a separate backend instance can use `gem.participant-only=true` (or `GEM_PARTICIPANT_ONLY=true`). Its allowlist filter accepts only GET /api/participant/event; it rejects administrator and other endpoints. This is a development foundation, NOT a production deployment/security review. Before public rollout, serve a participant-only frontend and route its same-origin HTTPS API calls only to that isolated backend, keep administrator endpoints private/authenticated, avoid logging access headers, restrict DB permissions and verify the public boundary in the actual deployment. No email or hosting changes are included.

## Verification
Run the backend Maven suite; start e2e profile against the dedicated myrtle_trip_e2e_test database; run the usual frontend build/unit tests and Playwright integration suite. The new integration scenario checks publication, snapshot isolation, access revocation, archive/restore and a small viewport.
