# MULTIGROUP-8B — Commissioner invitations and account management (DEV)

Baseline: committed API/UI 20261229-123542. API commit a86579606e5386327bf0153451255cf55d20c0c2; UI commit 12cdbb4baf7b1e298766f315d964bc99898145b8.
System registry stays V002; group databases stay V011.

## What changes

- In System Administration > Administrators, a System Administrator can enter a new Commissioner's name and email, explicitly assign one or more groups, and confirm a real DEV Cognito invitation.
- Cognito generates the identity and temporary password. The initial creation suppresses delivery; GEM binds the returned immutable issuer/subject to the registry, commits the assignments and audits the creation before asking Cognito to send the invitation. The recipient can sign in with the emailed temporary password, choose a new one, and enter assigned active groups without another approval.
- No System Administrator grants through invitations; the existing explicit role editor and MFA restrictions remain. Existing Cognito accounts are never automatically adopted based on matching emails. Their existing signed-in access request/approval path still works.
- Existing Edit Administrator continues to control GEM access, active/inactive state and assignments (including removal and restoration). An inactive account can still authenticate at Cognito, but all GEM group/system permissions are denied by the current registry. No account deletion, password display, shared passwords or automated Cognito-side disabling.
- If delivery needs to be retried, use **Resend initial invitation** for the existing active Commissioner. Cognito must return the same immutable subject/username and email, enabled, in FORCE_CHANGE_PASSWORD state. The DEV pool uses email sign-in; the lookup and RESEND requests therefore use the registry email address, checking the existing immutable subject/username before and checking the returned identity after RESEND. Authorization remains by issuer/subject. Cognito does not provide an atomic subject precondition for RESEND, so do not concurrently change/delete/recreate an account in the Cognito console during this operation. This refuses confirmed accounts, changed addresses, disabled/deleted identities, System Administrators, self-resend, and accounts without assignments. Resend generates a fresh temporary password and invalidates the old one. It is not a general password reset. Normal Cognito recovery is used after first sign-in, where the recovery address has been verified.
- GEM does not assert that an entered email is independently verified; authorization is by issuer/subject, not email. Cognito's configured verification/recovery rules apply. Review verification status during the DEV smoke test; never mark an address verified solely because it was entered into the invitation form. The original access request flow requires a verified email.
- The historical audit remains append-only. No database migration, new table or additional registry grants. No scoring, participant or email-capture changes.

## Apply and test

Extract the changed-file ZIPs to their respective project roots (API ZIP root is the **outer API repo**, containing the myrtle-trip-api directory, matching the committed baseline; UI ZIP root is the UI repo). Overwrite the changed files only. Stop/restart the Secure DEV app after rebuilding. No need to reprovision existing DBs or repeat scoring rehearsals.

From the inner API Maven project:

    .\mvnw.cmd test

From the UI project:

    npm test
    npm run build

The invitation capability is disabled until explicitly configured. Ordinary offline DEV is unchanged. Existing Secure DEV work continues even if no invitation profile is configured.

### One-time DEV IAM setup (required for live invitations)

The Cognito app client secret authenticates the OAuth2 client; it is not an AWS IAM credential. GEM uses AWS SDK for Java 2.x for the two invitation operations. In the AWS IAM/Identity Center environment, arrange an explicitly named **short-lived/assumed-role** profile, e.g. gem-dev-invitations, with only these two permissions on the existing GEM DEV Cognito user pool:

    cognito-idp:AdminCreateUser
    cognito-idp:AdminGetUser

Use the policy example in auth-dev/aws/gem-dev-commissioner-invitations-iam.example.json, replacing the resource placeholders with the exact pool ARN shown by the **gem-auth-dev** CloudFormation stack/pool. Do not use the AWS root account, admin-wide credentials, GLM pool, future PROD pool, wildcard pool permissions, or an access-key pasted into STS variables/source. If your AWS access uses Identity Center, use the normal AWS CLI SSO-profile setup and login (aws configure sso, aws sso login --profile gem-dev-invitations); if you already have a narrowly scoped assumed-role profile, use it instead. The precise IAM setup depends on your existing account access model: confirm that before creating any policy or credentials. Do not alter the existing Cognito stack solely to enable invitations.

In the existing STS **gem-secure-dev** launch configuration (not ordinary/offline DEV), add only:

    GEM_DEV_INVITATION_AWS_PROFILE=gem-dev-invitations

Use your actual named profile if different. Confirm the existing GEM_COGNITO_* settings still refer to the DEV pool. The application uses the existing region/pool ID, and deliberately refuses the default AWS profile. Keep all existing DB, Vite, MFA and app-client settings. Start the same API and Vite commands used in 8A. Removing this optional variable disables invitations without altering accounts.

The DEV invitation path is the one intentional exception to golf-message capture: clicking Send invitation or Resend sends a **real Cognito email** to the selected address. Use only a test address you own/control. Do not invite actual trip participants as a test. The app will not initiate an AWS provisioning action.

## Focused DEV verification

1. First start without GEM_DEV_INVITATION_AWS_PROFILE. In System Administration > Administrators, Invite Commissioner is disabled; existing account editing, group switching and access requests still work.
2. Configure the dedicated profile and restart. Sign in as the existing DEV System Administrator (using the existing MFA policy). Select Administrators > Invite Commissioner. Use a unique email address you control, a test display name, and only the already-created 8A test group. Verify the submit control requires a group; the confirmation names the email; no System Administrator checkbox is available.
3. Confirm once. Verify one active Commissioner account with only the test group and Activity showing account creation, assignment and provider acceptance. Check the actual test mailbox (provider acceptance is not a guarantee of delivery). If desired, resend **before** first sign-in and verify the newer temporary password is the one accepted.
4. Sign out (or use a separate browser profile). Use the normal local GEM URL and the invited credentials, set a new password through Cognito. No further GEM request/approval should be needed. Verify only the test group is selectable, Myrtle Beach and System Administration are not accessible, and direct attempts at their routes are denied. Confirm participant read-only link behavior is unchanged. Check the provider's email verification/recovery status; if an address is not verified, use the supported verification process rather than bypassing it.
5. As System Administrator edit the Commissioner account: assign a second group temporarily, remove that assignment, deactivate, then restore. Verify access follows the latest registry decision, even in a pre-existing session. Leave the synthetic account inactive or retain it for future DEV testing, as desired. An accepted initial invitation must not be reset via Resend; this is not forgotten-password recovery.
6. Try inviting the same email again: no duplicate account or reassignment. Verify a Commissioner cannot invoke either invitation endpoint, and mutations require CSRF and reject a group header. Existing verified access requests can still be approved explicitly. Secure DEV golf emails remain captured only.

### Failure handling

- Invalid email/group selection or an existing GEM account/access request: no provider create operation. Use the existing account editor or request review.
- Existing Cognito identity: no email-based registry bind; inspect the existing account or use the existing sign-in/request process.
- AWS creation or registry commit fails: do not blindly retry. A suppressed provider identity might exist, but no confirmed GEM assignment or invitation has been made. Review the DEV pool and registry together; after verifying no assignment and no other usage, an operator may reconcile the orphan in DEV. No automatic delete/reuse or adoption. Never delete a legitimate existing Cognito identity to make an invitation succeed.
- If the registry account committed but email delivery was not confirmed, the UI retains the new account and points to Resend. Inspect the mailbox and DEV user state before requesting another password. AWS provider errors are sanitized, no credentials/tokens/passwords in GEM logs/API; uncertain outcomes are not presented as delivered.
- A registry failure after Cognito accepts a resend may leave an email sent without a corresponding success-audit entry; confirm in the mailbox/provider before retrying. AWS is not part of the PostgreSQL transaction.

References:
- https://docs.aws.amazon.com/cognito-user-identity-pools/latest/APIReference/API_AdminCreateUser.html
- https://docs.aws.amazon.com/cognito-user-identity-pools/latest/APIReference/API_AdminGetUser.html
- https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/credentials-profiles.html

## Verification in the patch workspace

- UI: npm test — 55 files / **446 tests passed**. npm run build — success; Vite reported the existing large-chunk warning (no build failure).
- API: compiled the invitation gateway/service/routing matcher against actual AWS SDK and Spring dependencies with Eclipse Java compiler; **50 focused JUnit tests passed** (new and existing registry, Cognito gateway/settings, route matcher, MFA and runtime guard tests). An unrelated group-data-source reference in the participant capture URL was a compile-only stub, not exercised by those tests. The full Maven build and Spring MockMvc boundary suite could not be executed in this workspace (Java runtime only, not a complete JDK; Maven dependency resolution incomplete). Run the full Maven suite on the normal Windows JDK 21 environment.
- Live Cognito/IAM, email receipt, password-change/login and PostgreSQL verification remain the focused local DEV acceptance gate. No AWS invitations, IAM changes, real data changes or deployments were performed here.

### DEV resend correction (December 29)

The first live invitation created the Cognito identity and GEM assignment successfully, but the resend call using the provider-generated username failed with "Username should be an email." A direct CLI resend using the recorded email succeeded and the recipient received it. The gateway now resolves the email to the immutable identity before the email-based request, with the existing pending-state and returned-subject checks. Three regression tests cover email reassignment, mismatched returned identity and a missing address. The corrected gateway passed 53 focused JUnit tests; run the full Maven suite and resend from GEM before first sign-in to confirm. No IAM or migration changes.

### Invitation lifecycle correction (December 29)

The invitation now has a distinct lifecycle: `AWAITING_FIRST_SIGN_IN` (new GEM-issued invitation), `ACCEPTED` (successful authenticated GEM access), or `NOT_APPLICABLE` (non-invited account). The Administrators list labels only GEM invitations and allows Resend only for a pending invitation and an otherwise eligible account. The full append-only registry audit provides the durable status; `INVITATION_ACCEPTED` is recorded once under the existing control-plane lock after the invited user's authenticated permissions resolve. There is no new migration, Cognito lookup during list rendering, or permission change. The backend rejects accepted/non-invited accounts and continues to verify Cognito's exact subject, email and initial-password state before any resend. First sign-in remains complete across deactivation, reactivation and assignment edits. If the audit writer is temporarily unavailable, authorized access remains available and the next permissions check retries.

For the already-invited DEV test account, refresh its signed-in GEM browser (or sign out and sign in again), then refresh System Administration. Verify "First sign-in completed" and no Resend button. No new account or invitation is necessary. If desired, verify toggling account activity does not restore Resend. Existing manually approved accounts are not eligible for GEM initial invitation resend; use the appropriate Cognito recovery process instead.

Patch verification: 56 focused Java tests passed; full UI suite 55 files / 447 tests passed and UI build succeeded (existing bundle-size warning). Two new Spring MockMvc boundary tests are included for authorized-only recording and retry; run the full Maven suite locally because this workspace does not have the complete Java build toolchain.

## Suggested commits after local verification

API: MULTIGROUP-8B: Add scoped DEV Commissioner invitation and resend workflow
UI: MULTIGROUP-8B: Invite and manage Commissioner accounts from System Administration

See GEM-MULTIGROUP-9-AWS-ROADMAP.md for deployment and Sleep/Wake planning. No PROD release or new cloud infrastructure is authorized by this milestone.
