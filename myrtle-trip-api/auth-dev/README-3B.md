# GEM MULTIGROUP-3B — DEV registry authorization

Baseline: committed `gem-api-20261228-144608.zip` — 409 core tests and
26 isolated auth tests; live Cognito DEV login/logout/TOTP verified.
Ordinary GEM API smoke test passed after V011. System DEV registry V001,
Myrtle Beach PROVISIONING; no registered admin accounts at this baseline.

## Scope

This patch modifies only `auth-dev`, the local-only diagnostic module.
The ordinary STS/Maven API and UI, DEV/PROD group DBs (V011), system Flyway
V001, AWS stack and group routing code stay unchanged. The normal API is
still private/unprotected until the integration milestone. Never publish
this diagnostic app or the normal unprotected API.

- `GET /api/auth/session`: verified identity and a calculated
  `mfaEvidence` value, not tokens, roles or group access.
- `GET /api/auth/permissions`: when registry mode is enabled, read
  `gem_system_dev` on 127.0.0.1:5432; determine permissions from the
  signed Cognito issuer and subject, not email, browser input or Cognito
  groups. Every request rechecks the active registry account, admin flag
  and active group assignments; no cached permissions or fallback group.
- Eligible System Administrators need explicit evidence of password plus
  TOTP in the **already-validated signed ID token**. Specifically, the
  documented Cognito level 4 ACR and pwd/otp/mfa AMR, local identity,
  and authentication time less than 30 minutes old. Missing, stale,
  malformed, weaker or federated evidence denies System Admin access.
  Dual-role admins cannot downgrade to Commissioner to bypass MFA.
- Commissioners can have optional MFA; they must be assigned to an ACTIVE
  group. System Administrators may see all ACTIVE group choices and their
  individual Commissioner assignments. A provisioning/suspended group
  cannot appear as an operational choice. No actual group data access is
  implemented yet (including for System Admin).
- Login requests use prompt=login to require fresh interactive
  authentication. All 3A signature, issuer, audience, state, nonce, PKCE,
  expiry, logout and CSRF checks remain. No token is returned to the browser.
- The only database credential the harness accepts is the local
  myrtle_app password, supplied transiently to the script in registry mode.
  The harness uses fixed local database/username and read-only JDBC
  transactions (rolled back), no default datasource, no write endpoint.
  This leverages the existing DEV owner account for local verification;
  actual deployment will use a dedicated least-privilege registry runtime
  identity as part of integration, not the local owner.
- Separate operator-only enrollment SQL adds exactly one initial DEV
  System Administrator and one self Commissioner assignment. It refuses a
  nonempty/unexpected registry and verifies the known provisioning group.
  No schema or business-data changes. No production users/test rows.

The AWS Cognito authentication-level feature is rolling out gradually.
If the live pool doesn't supply signed ACR/AMR, we will not accept mere
MFA enrollment/preference as proof of actual multi-factor sign-in.
Stop before enrollment and report the evidence result. No additional AWS
resources or access keys are needed for the normal path.

AWS docs:
https://docs.aws.amazon.com/cognito/latest/developerguide/cognito-user-pools-step-up-authentication.html
https://docs.aws.amazon.com/cognito/latest/developerguide/amazon-cognito-user-pools-using-the-id-token.html

## Step 1 — Focused Maven tests

Extract into the API Maven project root (pom.xml + mvnw.cmd).
Stop any old auth-dev process on 8082; normal STS API can remain running.

```powershell
.\mvnw.cmd -f .\auth-dev\pom.xml test
```

Expected **58 tests** (26 retained, 32 added).
No actual AWS or PostgreSQL connections in the automated tests.
Core API POM and tests unchanged. No need to run the ordinary 409-test
suite for this isolated patch.

## Step 2 — Live proof of authentication (NO registry change)

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\auth-dev\Start-GEM-CognitoDev.ps1
```

Use the same four DEV stack outputs and the app client secret at the
local secure prompt. Do not share secrets, tokens, QR codes, or MFA codes.
Open http://localhost:8082/, sign out if necessary, sign back in, and
complete the authenticator challenge. The session response should report:

```json
{
  "authenticated": true,
  "gemGroupAccess": false,
  "mfaEvidence": "VERIFIED"
}
```

The actual response also contains issuer/subject/verified email. The
diagnostic reports only a calculated evidence enum, not the signed token.
If MISSING or INSUFFICIENT, **stop**; send only that evidence value and
whether a real MFA challenge occurred. Do not change Cognito settings or
register your account yet.

## Step 3 — Only after VERIFIED is confirmed and approved

Stop auth-dev; leave regular GEM API private. Launch registry mode first
without changing database rows:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\auth-dev\Start-GEM-CognitoDev.ps1 -Registry
```

Enter the four Cognito DEV outputs, app client secret, then normal local
myrtle_app password at the secure prompts. Sign in and confirm
`/api/auth/session` evidence VERIFIED; `/api/auth/permissions` must return
403 for your presently unregistered identity. If unavailable (503), stop
and inspect the local registry connection. No rule bypass.

Once approved, use **another** PowerShell window to enroll:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\auth-dev\Enroll-GEM-FirstDevAdmin.ps1
```

Type ENROLL FIRST DEV ADMIN, enter the local myrtle_app password at psql,
and paste the exact issuer and subject from your own VERIFIED session,
then display name and verified email. The script checks this environment
is the existing untouched Ohio DEV registry, then inserts two registry
rows in one transaction. Operator input is a controlled bootstrap only;
no web endpoint can self-register or assign permissions. It refuses
rerun after any enrollment. Use the session JSON, not a typed guess or
the email as an identity key. Do not upload any database dump.

Refresh `http://localhost:8082/api/auth/permissions` in the signed-in
session (no new permissions are cached). Expected:

```json
{
  "authorized": true,
  "gemGroupAccess": false,
  "systemAdministrator": true,
  "mfaEvidence": "VERIFIED",
  "authorizedGroups": []
}
```

Groups remain empty because Myrtle Beach is still PROVISIONING; the
Commissioner assignment is present in the registry but is not yet an
active operational choice. This is deliberately not a group-routing token.
Verify `/api/trips` still returns 403, logout and check permissions
returns 401. No group schemas or business data accessed. No activation of
Myrtle Beach or creation of other accounts until the next step.

## Validation

Source-only workspace: Java rule and JDBC lookup classes compile against
minimal compile-only Spring API stubs; a JVM probe of the authorization
rules ran independently. The full Maven dependencies, PostgreSQL
execution, PowerShell, and Cognito round trip must be verified locally.
The SQL and PowerShell are not executed here. No credentials are embedded.
