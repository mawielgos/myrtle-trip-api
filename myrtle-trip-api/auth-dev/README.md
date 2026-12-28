# GEM MULTIGROUP-3A — Cognito DEV authentication

**MULTIGROUP-3B update:** Follow [README-3B.md](README-3B.md) for the current authorization verification and updated test count. Instructions below are the original 3A record.

Baseline: committed API `2c15555fa720261421dfc56ba7970f36d2e888a6`
(`gem-api-20261228-131521.zip`), 409 API tests, both local group DBs V011,
system DEV registry V001/PROVISIONING.

## What this milestone does

This is a **standalone, local-only verification module** inside the existing
GEM API repository, using Spring Boot 4.0.5/Java 21. No change to the ordinary
API's pom, configuration, Spring scan, database, mail service, tests or UI.
It contains no PostgreSQL driver, Flyway, JPA or GEM business service
dependencies. It is not a second production deployment. The reusable
authentication configuration will be integrated with the real API only
after registry authorization and scoped routing are wired.

Cognito managed login handles the password and MFA. A confidential app
client performs OAuth 2.0 authorization code flow with PKCE, state and
OIDC nonce, and the backend keeps provider tokens in its HTTP session.
Spring Security validates the signed ID token and standard OIDC claims;
additional checks require the exact DEV issuer, the correct audience,
Cognito token_use=id, a nonblank subject and an unexpired identity. The
session endpoint has no administrative authority and does not return raw
tokens, secrets or AWS credentials. Only issuer + subject will identify
a GEM administrator in the system registry; the optional verified email
is descriptive. No authorization by provider groups or email.

The harness is loopback-only HTTP (8082), has a unique HttpOnly SameSite=Lax
session cookie and CSRF-protected local logout followed by the fixed Cognito
logout URL. Production must use HTTPS with Secure cookies, actual session
expiry/revocation strategy, CSRF and authenticated group selection. Cognito
logout clears the provider browser session; this harness invalidates its
local session, not all issued Cognito tokens. No group access is enabled.

## 1. Focused tests (before creating any cloud resources)

Extract at the normal API Maven project root (containing pom.xml and mvnw.cmd).
A new auth-dev directory will be added. Java 21:

```powershell
.\mvnw.cmd -f .\auth-dev\pom.xml test
```

Expected: 26 tests. No network calls to Cognito in unit or mock-web tests.
The real identity provider round trip is a separate manual test below.
The tests simulate an OIDC principal **only in test source**, check the
login redirect/state/nonce/PKCE, invalid callbacks, no group data routes,
unscoped/expired session denial, CSRF and logout. The ordinary 409-test
Maven project is unchanged. Do not run the new auth-dev POM from the
ordinary app's STS Run Configuration.

## 2. Create the separate DEV user pool (AWS console)

Use your existing AWS administrative sign-in (with your current AWS
authenticator entry). The Cognito sign-in is a separate application
identity and needs its own authenticator enrollment. No new AWS IAM
account or IAM identity pool is needed for a GEM Commissioner.

- Sign into AWS and select the commercial region you use for GEM/GLM
  development (for example us-east-2), not a GovCloud/China endpoint.
- Open CloudFormation > Create stack > With new resources (standard).
  Choose the template upload option and select
  auth-dev/aws/gem-cognito-dev.yml.
- Stack name: **gem-auth-dev** (a new independent stack, not a GLM stack).
  Parameter MfaMode defaults to OPTIONAL. For the sole initial DEV
  System Admin candidate choose **ON temporarily** to allow managed login
  to walk you through TOTP setup. Do NOT invite other users while ON.
- Review: only a new DEV user pool (Essentials), confidential app client,
  DEV domain and managed-login branding. Sign-up disabled. Email sign-in,
  email password recovery, TOTP available. No Google, Microsoft, SMS,
  Identity Pool or IAM roles. Callback and logout URLs are only localhost.
  This uses AWS-provided managed login styling. DEV deletion protection
  is deliberately off so a partially failed DEV stack can roll back.
- Create the stack. Wait for CREATE_COMPLETE. If any resource fails,
  send the CloudFormation event error without credentials; do not modify
  any existing GLM/Cognito resource.
- In Cognito > User pools, select **gem-dev-user-pool**. Under Users
  choose Create user. Create your own DEV test user with your accessible
  email address and an invitation/temporary password. You can mark your
  own email verified if the console offers it and you control that address.
  Do not create or assign an administrator inside GEM yet.
- From CloudFormation stack Outputs obtain Region, UserPoolId, AppClientId,
  DomainPrefix. From Cognito > App clients > gem-dev-backend retrieve
  the **app client secret**. It is intentionally NOT a CloudFormation
  output. Do not paste the secret, temporary password, QR setup key,
  tokens or MFA codes into chat, Git, source or screenshots.

AWS documentation:
- https://docs.aws.amazon.com/cognito/latest/developerguide/user-pool-settings-admin-create-user-policy.html
- https://docs.aws.amazon.com/AWSCloudFormation/latest/TemplateReference/aws-resource-cognito-userpool.html
- https://docs.aws.amazon.com/AWSCloudFormation/latest/TemplateReference/aws-resource-cognito-userpoolclient.html
- https://docs.aws.amazon.com/AWSCloudFormation/latest/TemplateReference/aws-resource-cognito-managedloginbranding.html

## 3. Launch the verification server

From the same API Maven project root:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\auth-dev\Start-GEM-CognitoDev.ps1
```

Enter the four stack Outputs and the **app client secret** only into the
local PowerShell prompt. The script passes values to the child process
via temporary environment variables and restores them on exit. Nothing
is written to the repository. The existing API may be left running
separately on 8080. The harness only listens on 127.0.0.1:8082; do not
expose it through AWS, reverse proxies, a tunnel or your local network.

1. In Chrome or Edge open http://localhost:8082/ (use localhost, not 127.0.0.1).
   Check session should return an HTTP 401 before login.
2. Choose Sign in with Cognito; the browser should redirect to the exact
   new gem-dev Cognito managed login domain. Sign in with the DEV user's
   email and temporary password, then choose a new password.
3. Complete the Cognito TOTP setup if prompted. Add a **separate GEM DEV
   entry** to the same authenticator app you use for AWS. Never disclose
   its QR/secret or one-time codes. If not prompted during the first
   sign-in, sign out and sign in again while MfaMode is ON.
4. Successful return displays JSON:
   authenticated: true
   gemGroupAccess: false
   issuer: (your DEV user pool issuer)
   subject: (immutable Cognito subject, not an authorization grant)
   verifiedEmail: (email if verified)
   No raw tokens or passwords.
5. Try http://localhost:8082/api/trips while signed in; this must be denied
   (HTTP 403). No group data may be exposed.
6. Return to http://localhost:8082/ and use the Sign out button. Cognito
   clears its managed login browser session and redirects back to the
   harness. Check session must return 401 again.
7. Sign in again and confirm MFA is requested for your test Admin candidate.
   While there are still no Commissioner accounts, return to the
   CloudFormation DEV stack and Update stack using the existing template,
   changing only MfaMode from ON to OPTIONAL. Confirm Update complete.
   Sign out/in again and verify this Admin user's enrolled authenticator
   is still requested; if not, stop before assigning a GEM admin identity.
   Optional stays in effect for other future accounts. System Admin MFA
   configuration will be verified as part of subsequent admin enrollment;
   this diagnostic has no privileged role to enforce yet.
8. Ctrl+C stops the harness. Report test count, stack status, successful
   login, logout, unauthorized/forbidden results, and TOTP confirmation.
   Do not share credentials or raw tokens. No database changes, real
   registry account creation, PROD Cognito stack or regular app security
   activation in this milestone.

## Next

MULTIGROUP-3B: authorize the verified issuer/subject through GEM's system
registry, including inactive identities and explicit group membership. Then
3C bind authorized scopes to existing transaction routing, 3D integrate
login/logout/session and CSRF in the React UI. The ordinary API is the
existing unprotected private development API until those steps are complete;
do not expose it publicly.

Validation in task workspace: CloudFormation YAML structure and Maven POM
parse, DEV config/identity syntax checked with compile-only API stubs, and
the Java settings probe passed. Maven with actual Spring dependencies,
CloudFormation creation and Cognito login were not executed here. Local
tests and interactive Cognito verification are required before commit.
