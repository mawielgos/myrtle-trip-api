# MULTIGROUP-7B — local DEV MFA policy and captured daily update email

Replace the files in the 2026-12-29 08:43 committed API/UI baselines with these overlays. No Flyway migrations, SQL provisioning, PROD connection or database credential changes.

## STS configuration

Stop the Secure DEV API. Use its existing gem-secure-dev Spring Boot launch configuration. Add:

    GEM_DEV_REQUIRE_MFA=false

The default (missing variable or exact value true) requires the original fresh verified MFA for System Administrators. The relaxed setting is accepted only by the guarded loopback Secure DEV profile, against the existing fixed local DEV system/group databases. It is not accepted by Offline DEV, E2E, unknown or mixed profiles. The authenticated identity, role activation, Commissioner group assignments, active group mapping, physical DB identity and CSRF controls are unchanged. The registry/HTTP policy and router use the same policy; signed MFA evidence is never fabricated. Existing token and session expiry mechanisms still apply. Header indicates "Secure DEV · MFA NOT REQUIRED" for the relaxed setting, and only displays "MFA verified" if actual signed evidence is verified.

Keep GEM_MAIL_MODE=capture, GEM_DEV_UI_MODE=vite and all other credentials. Leave Offline DEV unchanged. The same npm run dev UI works with both profiles.

The API policy changes GEM authorization only, not the Cognito user pool challenge. After this patch passes tests, update **only** CloudFormation stack gem-auth-dev in us-east-2, keeping the existing template. Set MfaMode=OPTIONAL if previously ON; review the change set, ensuring the existing DEV user pool/client/domain are not replaced. Then in gem-dev-user-pool, Users, select your own DEV user and use Actions / MFA configuration to disable the authenticator preference. Do not change AWS console/IAM MFA or PROD identity configuration. Sign out and sign back in to GEM.

To restore MFA: first reenable and verify authenticator on your DEV Cognito user (set pool MfaMode=ON if enforcing for all DEV users), then remove GEM_DEV_REQUIRE_MFA or set it true and restart the API. Sign out and authenticate again. Do not use this override in future PROD deployments. CloudFormation update is unnecessary if pool already OPTIONAL. Keep the same pool ID and username.

## Daily Update Email

Secure DEV Communications has the existing daily update editor, date/subject/notes, recipient selection, preview, explicit Capture Test Email and immutable delivery history. Capture always stays local even if SMTP variables are present; the startup guard still requires capture. The link uses the fixed local origin and explicit Myrtle Beach group (localhost:5173 with Vite; localhost:8082 in direct mode), not an externally configured participant URL or request Host. Capture uses the existing local .eml directory (GEM_MAIL_CAPTURE_DIR if set, else .gem/email-captures under your home directory). No real mail is sent and no external participant link is configured.

## Verification

Run the full Maven test suite using Java 21; then npm test and npm run build in the UI directory. Optionally run npm run test:e2e.

1. Start Secure DEV with MFA still configured in Cognito and GEM_DEV_REQUIRE_MFA=false. Sign in; expect the DEV-only MFA policy warning and actual evidence if MFA was used.
2. After making only the DEV Cognito changes above, sign out and sign in with password. Expect no authenticator challenge, group access and System Administration still available. Header indicates the relaxed policy, not verified MFA.
3. Open Myrtle Beach event / Communications. If link disabled, publish. Preview daily update including published event info. Verify capture mode displayed, localhost group link in the email, date/subject and appropriate recipients.
4. Capture one test email. Verify CAPTURED, no email sent, valid .eml and View Email in history. Do not distribute the capture or participant link.
5. Confirm published participant page still works in an incognito window and no admin access without login. Leave DEV group active.
6. Restore MFA if desired using the steps above. No PROD changes.

No new database migration; DEV/PROD V011 and system DEV V002 remain unchanged. Capturing test emails writes local DEV delivery-history rows only. Deployment to AWS will require separate production policies, production group provisioning, restricted snapshot-reader credentials and production mail configuration.
