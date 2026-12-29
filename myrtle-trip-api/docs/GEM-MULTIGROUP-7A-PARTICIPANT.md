# MULTIGROUP-7A — Secure DEV participant portal

Apply these full-file overlays to the committed 2026-12-29 07:49 GEM API and UI baselines. No schema changes or PROD operations are included.

## STS and Vite

* Stop Secure DEV API if running. In its existing STS launch configuration add the environment variable:
  `GEM_ROUTED_PARTICIPANT_PASSWORD` = existing password for `gem_dev_myrtle_reader` (the SELECT-only role previously provisioned).
* Keep all other settings, including `GEM_DEV_UI_MODE=vite`, `GEM_MAIL_MODE=capture`, and profile `gem-secure-dev`.
* Use the existing `npm run dev` Vite session at http://localhost:5173. Restart/refresh the browser if necessary. No special UI build.
* Offline DEV uses the original database credentials; do not add the new variable to that launch config.
* If the original reader password is unavailable, stop and review; do not rerun the old provisioning script because it also resets the registry reader password.

## Behavior

Communications now includes Participant Portal publication, preview, replace and disable in Secure DEV. Links contain an explicit group slug in the query followed by the existing opaque token in the URL fragment. The secure browser requests the fixed public projection with separate group and token headers, without opening administrative scope. The server checks the exact active registry mapping, verifies the physical DB marker, uses the separate read-only pool, and checks the registry again before returning the snapshot. Only the existing published projection is returned, not live tables, unpublished scores, credentials or admin data. A stale Secure DEV participant request is denied under Offline DEV. Existing offline links and publishing remain unchanged.

Use local DEV only. The old group reader has SELECT on all group tables, but the public endpoint only executes the fixed published-snapshot query. Before AWS deployment provision a narrower dedicated snapshot-reader role and production ingress/abuse controls. No external email or external access is enabled; daily update email remains disabled in Secure DEV.

## Verify

From API project: `mvnw.cmd test` (Java 21). From UI project: `npm test`, `npm run build`.

1. Start Secure DEV using STS. Open the completed Myrtle Beach event, then Communications. Existing published link may already be enabled; if not, publish.
2. Open Preview in a private/incognito window. It should show the published data, SECURE DEV banner and no Cognito prompt. Inspect the URL locally: /participant?group=myrtle-beach#... (do not send or screenshot the token).
3. In that window, opening the normal root should still require sign-in.
4. Replace link in the admin window; refresh old preview to verify it no longer works. Open new preview. Disable and refresh to verify unavailable. Republish when done if you want participant access enabled.
5. In System Administration suspend Myrtle Beach and refresh preview (unavailable); reactivate and refresh. Leave the group ACTIVE.
6. Optionally stop Secure DEV and restart Offline DEV, then refresh the secure link (must not fall back). The normal offline event workflow should continue working.
7. Commit after tests. Do not run the patch on PROD.
