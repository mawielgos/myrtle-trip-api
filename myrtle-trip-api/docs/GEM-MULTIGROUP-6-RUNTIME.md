# MULTIGROUP-6 — One GEM UI, STS + Vite development

Baseline: committed API/UI 20261228-225238 (MULTIGROUP-5). Use these STS/Vite patches **instead of** the initial UNIFIED-RUNTIME patches. Both group databases remain V011; system DEV registry remains V002. No database migrations, registry changes or Cognito stack changes.

## Install (once)

Overlay the two ZIPs on their respective project roots. Remove only these three obsolete tracked files from the UI root:

    Remove-Item .\secure-dev.html, .\vite.secure.config.js, .\src\secure\main.tsx

The old build:secure command is a compatibility alias for the normal build. No separate dist-secure directory or copied secure UI is needed.

## STS: ordinary development

Use the current Spring Boot App main type com.myrtletrip.MyrtleTripApiApplication. Select exactly one profile. Stop the old API before changing profiles; both now bind to **127.0.0.1:8082**. Remove old explicit server.port=8080 overrides. Do not run the standalone Cognito test harness on 8082.

### GEM - Offline DEV

Profile: gem-offline-dev
Existing environment:
- MYRTLE_DB_URL=jdbc:postgresql://localhost:5432/myrtle_trip
- MYRTLE_DB_USERNAME=myrtle_app
- MYRTLE_DB_PASSWORD=(existing local DEV DB password)
- GEM_MAIL_MODE=capture

No Cognito or registry credentials required, no internet login. No PROD access.

### GEM - Secure DEV

Create a second local-only STS Spring Boot launch configuration with the same main type; profile gem-secure-dev. Use the **Java 21 JDK**. Set:

- GEM_DEV_UI_MODE=vite
- GEM_MAIL_MODE=capture
- GEM_COGNITO_REGION=us-east-2
- GEM_COGNITO_USER_POOL_ID=us-east-2_RMg8bc3aK
- GEM_COGNITO_CLIENT_ID=31jp05fc4aloat6rp4vqtekhh7
- GEM_COGNITO_DOMAIN_PREFIX=gem-dev-178766618462-us-east-2
- GEM_COGNITO_CLIENT_SECRET=(existing DEV app client secret, not your personal login password)
- GEM_ROUTED_REGISTRY_PASSWORD=(gem_dev_registry_reader password)
- GEM_ROUTED_GROUP_PASSWORD=(gem_dev_myrtle_writer password)
- GEM_ROUTED_REGISTRY_WRITER_PASSWORD=(gem_dev_registry_writer password)

Keep credentials private; never commit or upload exported STS launch settings containing passwords. No ordinary MYRTLE_DB_* credentials needed in Secure DEV. The profile retains the scoped datasource, disabled startup group migrations, capture mode, separate registry and isolated group mapping.

## VS Code

Run once in UI root:

    npm run dev

Open exactly **http://localhost:5173/** (not 127.0.0.1:5173 for Cognito). The development server is loopback-only and has a fixed port; if occupied, stop the old Vite process. No build or install script is needed for daily development.

Vite's /api, Cognito login-start and logout proxy uses the same backend port 8082 regardless of profile. The common UI first verifies /api/runtime, which reports only the running server mode. It cannot turn authentication off via query strings, browser storage, login failures or a missing backend. Offline DEV uses its usual hot reload. Secure DEV automatically reloads the page when source modules change so the pinned authorized group context is never rebound in an existing document. Your server-side session remains valid until expiry/sign-out. Review or save in-progress edits before source changes.

Switch modes by stopping the API and launching the other STS configuration. Keep Vite running and refresh/open http://localhost:5173/. Do not keep stale tabs open. Offline denies old secure scoped/CSRF requests and old auth/system routes. Secure denies missing group scope and unauthorized access. Secure bookmarks in offline mode show an explicit link to the offline root.

## Authentication boundary

The existing allow-listed Cognito callback http://localhost:8082/login/oauth2/code/cognito and logout callback http://localhost:8082/signed-out do not change. Vite forwards login initiation and sign-out POST, not the provider callback. The API holds the OAuth session and validates state, nonce, PKCE, identity, MFA and registry authorization. The local HTTP-only session cookie remains on localhost (cookie scope does not include ports). Success, failure and logout return to the fixed localhost:5173 UI selected by GEM_DEV_UI_MODE=vite. There are no browser-supplied redirect destinations, forwarded-header trust or cross-origin credentialed API requests. The original Host and Origin must match the selected exact loopback UI on protected API/auth/logout requests. A direct cross-port browser request is not a proxy request. The local Vite and API processes are both trusted development services; don't run them on a public network.

## Optional built UI preview (not daily development)

    npm run build

With Vite stopped if desired, set Secure DEV GEM_DEV_UI_MODE=direct (the default when unset). Restart API. Open http://localhost:8082/. The API serves the common dist directory directly; no copy/install. Default dist path from the API Maven project's working directory is ../../myrtle-trip-ui/dist; override GEM_UI_DIST with the absolute dist directory if needed. Offline DEV can also serve the built UI and browser routes at 8082. These are local profiles only. The AWS deployment will package the same UI artifact with a secure-only production API and HTTPS; production runtime/packaging is deferred.

The older Start-GEM-SecureDev.ps1 is retained as an optional convenience, defaults to -UiMode vite, and requires no UI build. The Install-GEM-SecureUi.ps1 now only verifies the optional common built UI.

## Regression tests

API:
    .\mvnw.cmd test

UI:
    npm test
    npm run build
    npm run test:e2e

Existing E2E integration: STS e2e API port 8081, isolated DB, Vite mode e2e on 5174; unchanged. Stop the ordinary Vite if needed for Playwright smoke port 5173.

## Manual smoke

1. Start Offline DEV in STS and npm run dev in VS Code. Open localhost:5173; verify Offline DEV, Events, 2026 completed event. Verify automatic reload after saving a UI edit.
2. Stop the API only, launch Secure DEV in STS. Refresh the same Vite URL; sign in, MFA, group Events, System Administration and Return to GEM. Verify sign-out returns to the Vite URL and data cannot be read without signing in.
3. Stop Secure DEV, restart Offline DEV. Refresh the same URL; no login. Group-scoped requests in old secure documents are denied.
4. Optional built preview only: build UI, select direct, open localhost:8082.

Suggested commits:
API: MULTIGROUP-6: Unify local runtime with fixed Vite and direct UI origins
UI: MULTIGROUP-6: Shared runtime bootstrap and secure Vite development
