\set ON_ERROR_STOP on
BEGIN;
DO $$
BEGIN
    IF current_database()<>'gem_system_dev' OR current_user<>'postgres'
        OR to_regclass('public.trip') IS NOT NULL OR to_regclass('public.player') IS NOT NULL
        OR to_regclass('public.flyway_schema_history') IS NOT NULL
        OR (SELECT version FROM public.flyway_system_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1) IS DISTINCT FROM '002'
        OR NOT EXISTS(SELECT 1 FROM public.gem_group WHERE group_id='ee3846bb-5b7f-4988-bc87-bb071b728424'::uuid
            AND connection_ref='myrtle-beach-dev' AND expected_database_name='myrtle_trip')
        OR NOT EXISTS(SELECT 1 FROM public.gem_admin_user WHERE active AND system_admin)
    THEN RAISE EXCEPTION 'Unexpected local system DEV registry state'; END IF;
    IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname='gem_dev_registry_writer') THEN
        CREATE ROLE gem_dev_registry_writer LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOREPLICATION NOBYPASSRLS;
        COMMENT ON ROLE gem_dev_registry_writer IS 'GEM local secure DEV registry writer';
    END IF;
    IF NOT EXISTS(SELECT 1 FROM pg_roles r WHERE rolname='gem_dev_registry_writer' AND rolcanlogin
        AND NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
        AND shobj_description(r.oid,'pg_authid')='GEM local secure DEV registry writer'
        AND NOT EXISTS(SELECT 1 FROM pg_auth_members WHERE member=r.oid))
    THEN RAISE EXCEPTION 'Unexpected existing registry writer role'; END IF;
END $$;
\password gem_dev_registry_writer
GRANT CONNECT ON DATABASE gem_system_dev TO gem_dev_registry_writer;
GRANT USAGE ON SCHEMA public TO gem_dev_registry_writer;
GRANT SELECT ON public.gem_group, public.gem_admin_user, public.gem_group_commissioner,
    public.gem_admin_access_request, public.gem_system_audit TO gem_dev_registry_writer;
GRANT INSERT (group_id,slug,display_name), UPDATE (display_name,status,updated_at)
    ON public.gem_group TO gem_dev_registry_writer;
GRANT INSERT (admin_user_id,identity_issuer,identity_subject,display_name,email,system_admin),
    UPDATE (display_name,active,system_admin,updated_at)
    ON public.gem_admin_user TO gem_dev_registry_writer;
GRANT INSERT,DELETE ON public.gem_group_commissioner TO gem_dev_registry_writer;
GRANT INSERT (request_id,identity_issuer,identity_subject,verified_email,display_name),
    UPDATE (status,decided_by,decided_at)
    ON public.gem_admin_access_request TO gem_dev_registry_writer;
GRANT INSERT ON public.gem_system_audit TO gem_dev_registry_writer;
DO $$
BEGIN
    IF has_schema_privilege('gem_dev_registry_writer','public','CREATE')
        OR has_database_privilege('gem_dev_registry_writer',current_database(),'CREATE')
        OR EXISTS(SELECT 1 FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace
           WHERE CASE WHEN n.nspname='public' AND t.relkind IN ('r','p','v','m','f')
           THEN (t.relowner=(SELECT oid FROM pg_roles WHERE rolname='gem_dev_registry_writer')
                 OR has_table_privilege('gem_dev_registry_writer',t.oid,'TRUNCATE,REFERENCES,TRIGGER')
                 OR (t.relname<>'gem_group_commissioner' AND has_table_privilege('gem_dev_registry_writer',t.oid,'DELETE'))
                 OR (t.relname NOT IN ('gem_group','gem_admin_user','gem_group_commissioner','gem_admin_access_request','gem_system_audit')
                     AND (has_table_privilege('gem_dev_registry_writer',t.oid,'INSERT,UPDATE')
                          OR has_any_column_privilege('gem_dev_registry_writer',t.oid,'INSERT,UPDATE'))))
           ELSE false END)
        OR has_column_privilege('gem_dev_registry_writer','public.gem_group','connection_ref','INSERT,UPDATE')
        OR has_column_privilege('gem_dev_registry_writer','public.gem_group','expected_database_name','INSERT,UPDATE')
        OR has_column_privilege('gem_dev_registry_writer','public.gem_group','group_id','UPDATE')
        OR has_column_privilege('gem_dev_registry_writer','public.gem_group','slug','UPDATE')
        OR has_column_privilege('gem_dev_registry_writer','public.gem_admin_user','identity_issuer','UPDATE')
        OR has_column_privilege('gem_dev_registry_writer','public.gem_admin_user','identity_subject','UPDATE')
        OR has_column_privilege('gem_dev_registry_writer','public.gem_admin_user','admin_user_id','UPDATE')
        OR has_column_privilege('gem_dev_registry_writer','public.gem_admin_user','email','UPDATE')
        OR has_column_privilege('gem_dev_registry_writer','public.gem_admin_access_request','request_id','UPDATE')
        OR has_column_privilege('gem_dev_registry_writer','public.gem_admin_access_request','verified_email','UPDATE')
        OR has_column_privilege('gem_dev_registry_writer','public.gem_admin_access_request','display_name','UPDATE')
        OR has_column_privilege('gem_dev_registry_writer','public.gem_admin_access_request','identity_issuer','UPDATE')
        OR has_column_privilege('gem_dev_registry_writer','public.gem_admin_access_request','identity_subject','UPDATE')
        OR has_any_column_privilege('gem_dev_registry_writer','public.gem_system_audit','UPDATE')
        OR has_any_column_privilege('gem_dev_registry_writer','public.gem_group_commissioner','UPDATE')
    THEN RAISE EXCEPTION 'Unexpected registry writer privileges'; END IF;
END $$;
COMMIT;
\echo SYSTEM ADMIN DEV READY: gem_system_dev V002; DEV/PROD group databases unchanged.
