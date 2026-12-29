# MULTIGROUP-3C-3 — Secure DEV UI

Baselines: API 20261228-192846 (486 green tests); UI 20261227-201323.
DEV/PROD group schema V011, system DEV registry V001. Myrtle Beach ACTIVE.
No DB, AWS stack, credential, migration or scoring changes in this patch.

## What is enabled

- Separate secure entry at http://localhost:8082/secure/ on the same origin as the
  Cognito callback and server session. Sign-in, permissions, sign-out, explicit
  group selection and GET /api/trips are the only features enabled so far.
- Automatic selection for one authorized group; an explicit selector for multiple
  groups; no group request at all for an empty group list or rejected identity.
- Group selection and event data are kept in memory, discarded on switch,
  logout, permission revocation or session failure. Actual authority is always
  the server/registry, not the group selected in the UI.
- Native CSRF-protected POST logout; redirects to Cognito logout and then the
  fixed /signed-out return, which redirects to /secure/. No OAuth provider
  tokens enter the UI. No CORS/proxy configuration or authentication bypass.
- Read-only event list uses the existing trip summary contract. Deliberately
  excludes course/player management, event detail, score entry, mutations and
  participant traffic. No other business API endpoint is enabled.
- Offline DEV stays unchanged (npm run dev, API port 8080, profile
  gem-offline-dev). E2E profile and normal Vite build remain unchanged.

## Test

Extract the API ZIP in the API Maven root; extract the UI ZIP in the UI root.
Stop the previous Secure DEV API/harness before starting the new version.
Use normal Java 21 and Node settings.

API:

```powershell
.\mvnw.cmd test '-Dtest=SecureDevRequestBoundaryTest'
```

This tests the secure asset allowlist, authenticated CSRF token endpoint, actual
CSRF token POST logout, and the existing group request boundary. No DB needed.

UI (in its normal project directory with existing node_modules):

```powershell
npm test -- src/secure/SecureDevApp.test.tsx
npm run build:secure
```

The secure build is independent of npm run build, outputs only dist-secure,
and is served by the secure API (not a Vite server).

## Install and run

Note the UI project path (PowerShell Get-Location). In the API Maven root:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Install-GEM-SecureUi.ps1 -UiRoot "<absolute UI project folder>"
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Start-GEM-SecureDev.ps1
```

Replace the placeholder with the UI root containing package.json and dist-secure.
The installer copies the generated HTML and JS/CSS to target/gem-secure-ui.
It does not touch the normal UI build, DB or source code. Repeat installation
after a secure UI rebuild or Maven clean. The startup launcher selects the
known Java 21 JDK by default (override -JavaHome if needed); retains the
existing nonsecret Cognito defaults and prompts for the three secret values.

1. Open http://localhost:8082/secure/ (use localhost, not 127.0.0.1).
2. Sign in with Cognito and your authenticator. Expect Events, Myrtle Beach
   automatically selected, 2026 completed event with 16 players and 5 rounds.
   No group ID, edit/delete, or unavailable navigation should be visible.
3. Refresh, toggle Show archived. Explicit authorization is rechecked.
4. Sign out. Cognito returns to the Secure DEV sign-in screen. The old event
   must not be shown on refresh/back navigation.
5. Check /api/trips while signed out: 401. Signed-in requests without the
   group header still return 400; other business paths still return 403.
6. Return to regular STS "GEM - Offline DEV" + npm run dev. Confirm that
   the normal Events, Course Master and Player Master still work, no login.

If the secure page reports "Secure DEV UI not installed", rebuild/install.
The standalone identity diagnostics remain at http://localhost:8082/.
After the focused and live checks, run full Maven, Vitest and normal UI build
regressions before committing. Do not touch PROD or reprovision the DEV readers.
