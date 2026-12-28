-- Intentionally operator-only; never called by the web application.
-- The operator copies the issuer/subject from a VERIFIED, signed-in DEV session.
-- Not an automated identity proof. Refuses to create a second administrator.
\prompt 'Verified DEV issuer (from session JSON): ' issuer
\prompt 'Verified DEV subject (from session JSON): ' subject
\prompt 'Your display name: ' display_name
\prompt 'Your verified email (descriptive only): ' email
BEGIN;
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '20s';

DO $guard$
BEGIN
    IF current_database() <> 'gem_system_dev'
       OR current_user <> 'myrtle_app'
       OR to_regclass('public.trip') IS NOT NULL
       OR to_regclass('public.player') IS NOT NULL
       OR to_regclass('public.flyway_schema_history') IS NOT NULL
       OR to_regclass('public.flyway_system_schema_history') IS NULL THEN
        RAISE EXCEPTION 'Enrollment requires the dedicated local DEV system registry.';
    END IF;
    IF (SELECT count(*) FROM public.flyway_system_schema_history
        WHERE version='001' AND success) <> 1
       OR EXISTS (SELECT 1 FROM public.flyway_system_schema_history
                  WHERE version IS DISTINCT FROM '001' OR NOT success) THEN
        RAISE EXCEPTION 'Unexpected system Flyway state.';
    END IF;
END $guard$;

LOCK TABLE public.gem_group, public.gem_admin_user, public.gem_group_commissioner IN SHARE ROW EXCLUSIVE MODE;
CREATE TEMP TABLE first_admin_input (
    issuer text, subject text, display_name text, email text
) ON COMMIT DROP;
INSERT INTO first_admin_input VALUES (:'issuer', :'subject', :'display_name', :'email');

DO $guard$
BEGIN
    IF (SELECT count(*) FROM public.gem_group) <> 1
       OR NOT EXISTS (SELECT 1 FROM public.gem_group
            WHERE group_id='ee3846bb-5b7f-4988-bc87-bb071b728424'::uuid
              AND slug='myrtle-beach' AND status='PROVISIONING'
              AND connection_ref='myrtle-beach-dev' AND expected_database_name='myrtle_trip')
       OR EXISTS (SELECT 1 FROM public.gem_admin_user)
       OR EXISTS (SELECT 1 FROM public.gem_group_commissioner) THEN
        RAISE EXCEPTION 'Expected the untouched initial DEV registry. No enrollment made.';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM first_admin_input
        WHERE issuer ~ '^https://cognito-idp\.us-east-2\.amazonaws\.com/us-east-2_[A-Za-z0-9]+$'
          AND subject ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
          AND length(btrim(display_name)) BETWEEN 1 AND 150
          AND length(btrim(email)) BETWEEN 3 AND 320
          AND email LIKE '%@%') THEN
        RAISE EXCEPTION 'Invalid DEV issuer, subject or descriptive attributes.';
    END IF;
END $guard$;

WITH created AS (
    INSERT INTO public.gem_admin_user (
        admin_user_id, identity_issuer, identity_subject, display_name, email, active, system_admin
    )
    SELECT gen_random_uuid(), issuer, subject, btrim(display_name), btrim(email), true, true
    FROM first_admin_input
    RETURNING admin_user_id
)
INSERT INTO public.gem_group_commissioner (group_id, admin_user_id, assigned_by_admin_user_id)
SELECT 'ee3846bb-5b7f-4988-bc87-bb071b728424'::uuid, admin_user_id, admin_user_id
FROM created;

DO $verify$
BEGIN
    IF (SELECT count(*) FROM public.gem_admin_user WHERE active AND system_admin) <> 1
       OR (SELECT count(*) FROM public.gem_group_commissioner) <> 1
       OR NOT EXISTS (SELECT 1 FROM public.gem_group WHERE status='PROVISIONING') THEN
        RAISE EXCEPTION 'Enrollment verification failed.';
    END IF;
END $verify$;
SELECT g.display_name AS group_name, g.status, a.display_name AS administrator,
       a.active, a.system_admin, true AS commissioner
FROM public.gem_group g
JOIN public.gem_group_commissioner c ON c.group_id=g.group_id
JOIN public.gem_admin_user a ON a.admin_user_id=c.admin_user_id;
COMMIT;
\echo 'ENROLLED: one DEV System Administrator + Commissioner; group stays PROVISIONING. No group DB touched.'
