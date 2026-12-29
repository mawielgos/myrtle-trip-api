# GEM MULTIGROUP-3C-2 — explicit local offline / secure startup

Baseline: committed MULTIGROUP-3C-1 (437 API tests); DEV and PROD V011;
DEV registry V001. No Flyway changes or data migrations in this patch.

| Mode | Profile | Address | Login | DB |
| --- | --- | --- | --- | --- |
| Local Development | gem-offline-dev | 127.0.0.1:8080 | None | myrtle_trip |
| Secure DEV preview | gem-secure-dev | 127.0.0.1:8082 | Cognito | scoped myrtle_trip + independent gem_system_dev readers |
| Integration testing | e2e | 127.0.0.1:8081 | None | myrtle_trip_e2e_test |

These are **local development modes**, not deployment configurations.
Do not proxy the offline API or its Vite UI to the LAN/internet. No implicit
default mode, no request/UI bypass, no fallback from Cognito failure, and no
PROD database connection in any of these profiles. An absent, unknown, or
combined profile is rejected. Continue using the same V011 group schema in
DEV and PROD. Live mail is not available in these local modes.

## 1. Focused API tests before provisioning

Extract into the API Maven root, replacing only the files supplied.
In PowerShell:

```powershell
.\mvnw.cmd test '-Dtest=RuntimeModeGuardTest,SecureDevRequestBoundaryTest,CognitoDevSettingsTest,CognitoIdentityTest,CognitoMfaTest,RegistryAuthorizationTest'
```

The secure HTTP tests use a fixture controller, actual Spring Security and
group request boundary, no AWS and no PostgreSQL. They supplement the existing
live synthetic group routing checks; they do not substitute for starting the main
API with real Cognito and the actual scoped persistence unit.

## 2. Offline STS smoke check

Copy or edit your normal STS Spring Boot run configuration:
- Name: GEM - Offline DEV
- Active profiles: gem-offline-dev (or environment variable
  SPRING_PROFILES_ACTIVE=gem-offline-dev, not both conflicting)
- Keep the existing MYRTLE_DB_PASSWORD and ordinary myrtle_app username.
- MYRTLE_DB_URL (if explicitly set) must target localhost:5432/myrtle_trip.
- GEM_MAIL_MODE=capture.
- Keep the UI using its usual DEV backend on port 8080.

Start the API and UI; open Events, Course Master, Player Master. No AWS login
is needed. Continue ordinary development and E2E testing this way.
The old unspecified-profile launch now intentionally fails.

## 3. Secure DEV setup after tests and offline smoke check

Stop the old standalone auth-dev server on 8082. Do not use PROD or E2E
credentials. From the main API Maven root run:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\New-GEM-SecureDevReaders.ps1
```

This verifies the local registry and group identity/version before granting
SELECT to two dedicated PostgreSQL login roles. Choose two separate
passwords at the psql prompts; retain them privately. The PostgreSQL
administrative password for postgres is requested by psql, then each new
reader password is requested by the corresponding psql password command.
The registry grant and group grant are separate transactions: a failure in the
second can leave the first committed. Do not manually broaden privileges.
The known reader roles can be provisioned again while PROVISIONING if needed;
this resets their password. No database rows, migrations, status or PROD
are changed. Existing global PostgreSQL PUBLIC database CONNECT permissions
are not modified by this DEV-only setup. Production will require separately
verified cross-database isolation, runtime roles and network policy.

Next:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Start-GEM-SecureDev.ps1
```

Provide the four existing gem-auth-dev CloudFormation outputs, DEV client
secret, and both new reader passwords at the prompts. No secret is placed in
source or a command-line argument. The launcher sets temporary process
environment variables for this run (restored on exit). Do not share passwords,
tokens, or logs containing secrets.

The main application will validate the two actual database identities, registry
mapping, privileges and both Flyway histories without migrating. It requests no
tenant connection during creation of the global JPA persistence unit. Only the
scoped group datasource is registered as a Spring DataSource; there is no
ordinary database fallback.

Visit http://localhost:8082/ (not the regular Vite UI). Sign in and verify
the following:
- /api/auth/session: authenticated true, mfaEvidence VERIFIED.
- /api/auth/permissions: authorized true, systemAdministrator true,
  groupScopeOpened false, authorizedGroups [] (Myrtle Beach still PROVISIONING).
- /api/trips with no group header: 400 after successful login; with the exact
  Myrtle Beach group UUID: 403 until activation.
- Other business routes/mutations are forbidden. Signed-out requests to
  protected endpoints return 401.

For the explicit header test, use your browser developer console on localhost:8082:

```javascript
fetch('/api/trips', {headers: {'X-GEM-Group-Id': 'ee3846bb-5b7f-4988-bc87-bb071b728424'}})
  .then(async r => console.log(r.status, await r.text()));
```

Expect 403 before activation. Stop if the results differ. Do not manually
activate the registry group. Group activation, reading the actual event list,
secure UI, writes, participant isolation and production configuration are
subsequent controlled steps.

## Scope

The only allowed group endpoint is GET /api/trips. Authentication, permissions
and logout remain separate from the group scope. Group selection is explicit
and reauthorized on every request; an administrator requires verified recent
MFA even if also assigned as Commissioner. No local role claims are accepted
from browser inputs. The previously verified standalone auth-dev module is
unchanged for regression comparison, with the verified identity/MFA and registry
policy implementation copied into the root application for this integration;
retire the duplicate harness after verifying the runtime.
