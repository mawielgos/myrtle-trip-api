# GEM MULTIGROUP-3C-1 — Request-to-database authorization boundary

Baseline: `gem-api-20261228-152607.zip` — MULTIGROUP-3B committed.
409 core API tests; 58 auth harness tests; live signed Cognito MFA evidence
VERIFIED. System DEV registry V001 contains first System Administrator and
Myrtle Beach Commissioner assignment. Myrtle Beach remains PROVISIONING.
Both local group databases are V011.

## What changed

1. Enforce the **System Admin MFA condition inside the routing SQL** that
   already checks active identity, explicitly selected ACTIVE group, role,
   assignment and server-side connection mapping. Identities carry a
   request-specific proof flag derived exclusively from a trusted,
   validated OIDC session. Two-argument identities default to NO proof;
   even a dual-role System Admin/Commissioner is denied without MFA.
   Changing a user's role in the registry is checked on the next route;
   no role decisions cached in authentication sessions.
2. Introduce `GroupRequestScope`. Require an explicit, single, canonical
   lowercase UUID in the `X-GEM-Group-Id` header. Missing, repeated,
   comma-joined, noncanonical or malformed values cannot reach the registry.
   No default group, and no query/body fallback. The header selects a group,
   never authorizes it. It is internal application metadata, not UI text.
3. Add `GroupRequestScopeFilter` (not auto-registered). Takes the current
   verified identity from a trusted server-side supplier, not headers,
   query parameters, email, cookies outside the authentication context, or
   values supplied by the browser. Establish the authorized thread-bound
   scope around synchronous servlet dispatch before any JPA persistence
   context or transaction. Preserve the existing per-connection physical
   database/UUID verification, no nested scope or ambient transaction, and
   guaranteed scope cleanup. Deny async/error/forward/include redispatch,
   block asynchronous startup in the wrapped request. Missing identity =
   401; missing/invalid group = 400; denied group/role/MFA = 403; registry
   JDBC failure = 503. No SQL or secret error detail returned; no-store
   cache policy. An already committed failure is not rewritten.
4. Extend the existing synthetic two-group exercise. The synthetic System
   Admin is also assigned as Commissioner in both groups; verify denial
   without MFA in both. Temporarily promote a synthetic Commissioner and
   verify the existing password-only identity now fails even for their
   assigned group; the stronger identity can select another group. Restore
   the original role in a finally block. Exercise the new request-selection
   seam with real group-scoped Spring JPA and JDBC transactions, including
   unregistered/anonymous, missing-selection and MFA denial from the prior
   routing check. Retain all original isolation, rollback, concurrency,
   marker/pool and credential-crossing checks.

## Deliberate scope

**No root POM, Flyway migration, DB configuration, scoring, normal HTTP
endpoint, UI, or auth-dev change.** The new filter is not a bean and does
not run in the ordinary API. This is a small, independently verifiable
root API change before turning on the routed Spring profile. Do not assume
the existing normal private API is secured by this patch. The existing
3B diagnostic remains separate. No AWS changes and no real registry,
group or PROD activation/mutation.

In 3C-2, move/reuse the actual Cognito validation and MFA code from 3B in
the normal API's explicitly selected secure DEV profile. Integrate with
the Spring Security context (validate issuer, subject, audience, signed
ID token type, expiry, authentication strength and age on every request).
Never construct the proof flag from browser data or cached role claims.
The servlet filter must run **after authentication and CSRF** and **before
all group JDBC/JPA work**, with async disabled in registration and with
a deny-by-default endpoint policy. System registry control-plane and
participant read-only snapshot traffic are separate boundaries. Keep the
normal private STS configuration while the opted-in routed profile is
being verified. Disable Open EntityManager in View/tenant caches in the
routed profile; validate each tenant schema and marker independently, use
one scoped datasource for both JPA and JDBC, separate minimally privileged
credentials, no default group, no runtime migration. Do not activate
Myrtle Beach until the routed profile and credentials are verified.
No public access until the actual authenticated endpoint, UI and participant
isolation tests are complete.

## Apply and targeted tests

Stop normal STS API / auth-dev if running before applying to avoid hot
reload or concurrent verification. Extract at the normal API Maven
directory containing `pom.xml` and `mvnw.cmd`. Java 21:

```powershell
.\mvnw.cmd "-Dtest=GroupDatabaseRouterTest,GroupDatabaseIdentityTest,RoutingIsolationCheckTest,GroupRequestScopeFilterTest" test
```

Expected **68 tests**: 40 prior routing tests + 28 new cases. No DB or AWS
connections in these unit tests.

## Standalone PostgreSQL verification (after focused tests)

The previously used fixture script is unchanged:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Test-GEM-GroupRouting.ps1
```

This will prompt for VERIFY GROUP ROUTING and the local postgres password.
It uses only the three existing synthetic routing databases and local
maintenance connection for guarded setup; dedicated fixture role passwords
are rotated as before. No normal DEV, PROD, existing conventional E2E,
or real system DEV registry access. Do not run concurrently.

Expected additional verification lines:
```text
Verified registry-atomic MFA enforcement, dual-role denial, and role changes without cached authorization.
Verified request selection over real Spring JPA: explicit group and verified login required before transaction.
...
MULTIGROUP-3C-1 VERIFIED: MFA-aware group authorization and explicit authenticated request scope.
```

The existing 2A/2B verification lines and successful pool cleanup must
still appear. Synthetic registry V001 and tenant V011 remain.

Then run the ordinary API regression suite before committing:

```powershell
.\mvnw.cmd test
```

Expected **437 core API tests**. The separate 58-test auth-dev project
is unchanged and not included in the root test count. No UI changes,
no normal group DB or system registry changes. Normal private STS API
may be started again after verification.

## Task workspace validation

All changed production Java sources compiled against temporary compile-only
dependency stubs. A JVM probe exercised the actual router/request classes
with JDBC proxies and servlet stubs: missing/duplicate selection, MFA
parameter binding, active scope, cleanup, promotion and anonymous denial.
These are **not** real Maven, Servlet container, Spring Security,
PostgreSQL, or live Cognito results. The Maven suites and standalone
PostgreSQL verification must be run locally. No credentials or synthetic
authentication endpoints are introduced.
