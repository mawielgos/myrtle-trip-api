\set ON_ERROR_STOP on
BEGIN;
DO $$
BEGIN
    IF current_database() <> 'gem_system_dev' OR current_user <> 'postgres'
       OR to_regclass('public.trip') IS NOT NULL
       OR (SELECT count(*) FROM public.gem_group) <> 1
       OR NOT EXISTS (SELECT 1 FROM public.gem_group
          WHERE group_id='ee3846bb-5b7f-4988-bc87-bb071b728424'::uuid
            AND slug='myrtle-beach' AND status='PROVISIONING'
            AND connection_ref='myrtle-beach-dev' AND expected_database_name='myrtle_trip')
       OR (SELECT count(*) FROM public.gem_admin_user WHERE active AND system_admin) <> 1
       OR (SELECT version FROM public.flyway_system_schema_history
           WHERE success ORDER BY installed_rank DESC LIMIT 1) IS DISTINCT FROM '001'
    THEN RAISE EXCEPTION 'Unexpected local system registry state'; END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname='gem_dev_registry_reader') THEN
        CREATE ROLE gem_dev_registry_reader LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOREPLICATION NOBYPASSRLS;
        COMMENT ON ROLE gem_dev_registry_reader IS 'GEM local secure DEV registry reader';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles r WHERE rolname='gem_dev_registry_reader' AND rolcanlogin
        AND NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
        AND shobj_description(r.oid,'pg_authid')='GEM local secure DEV registry reader'
        AND NOT EXISTS (SELECT 1 FROM pg_auth_members WHERE member=r.oid))
    THEN RAISE EXCEPTION 'Unexpected existing registry reader role'; END IF;
END $$;
\password gem_dev_registry_reader
GRANT CONNECT ON DATABASE gem_system_dev TO gem_dev_registry_reader;
GRANT USAGE ON SCHEMA public TO gem_dev_registry_reader;
GRANT SELECT ON TABLE public.gem_group, public.gem_admin_user, public.gem_group_commissioner,
    public.flyway_system_schema_history TO gem_dev_registry_reader;
DO $$
BEGIN
    IF has_schema_privilege('gem_dev_registry_reader','public','CREATE')
        OR EXISTS (SELECT 1 FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace
            WHERE n.nspname='public' AND t.relkind IN ('r','p','v','m','f')
            AND has_table_privilege('gem_dev_registry_reader',t.oid,'INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER'))
    THEN RAISE EXCEPTION 'Registry reader has unexpected write privileges'; END IF;
END $$;
COMMIT;

\connect myrtle_trip
BEGIN;
DO $$
BEGIN
    IF current_database() <> 'myrtle_trip' OR current_user <> 'postgres'
        OR to_regclass('public.gem_group') IS NOT NULL
        OR to_regclass('public.trip') IS NULL
        OR (SELECT count(*) FROM public.gem_group_identity) <> 1
        OR NOT EXISTS (SELECT 1 FROM public.gem_group_identity
            WHERE group_id='ee3846bb-5b7f-4988-bc87-bb071b728424'::uuid)
        OR (SELECT version FROM public.flyway_schema_history
            WHERE success ORDER BY installed_rank DESC LIMIT 1) IS DISTINCT FROM '011'
    THEN RAISE EXCEPTION 'Unexpected local DEV group schema/identity'; END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname='gem_dev_myrtle_reader') THEN
        CREATE ROLE gem_dev_myrtle_reader LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOREPLICATION NOBYPASSRLS;
        COMMENT ON ROLE gem_dev_myrtle_reader IS 'GEM local secure DEV group reader';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles r WHERE rolname='gem_dev_myrtle_reader' AND rolcanlogin
        AND NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
        AND shobj_description(r.oid,'pg_authid')='GEM local secure DEV group reader'
        AND NOT EXISTS (SELECT 1 FROM pg_auth_members WHERE member=r.oid))
    THEN RAISE EXCEPTION 'Unexpected existing group reader role'; END IF;
END $$;
\password gem_dev_myrtle_reader
GRANT CONNECT ON DATABASE myrtle_trip TO gem_dev_myrtle_reader;
GRANT USAGE ON SCHEMA public TO gem_dev_myrtle_reader;
GRANT SELECT ON ALL TABLES IN SCHEMA public TO gem_dev_myrtle_reader;
DO $$
BEGIN
    IF has_schema_privilege('gem_dev_myrtle_reader','public','CREATE')
        OR EXISTS (SELECT 1 FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace
            WHERE n.nspname='public' AND t.relkind IN ('r','p','v','m','f')
            AND has_table_privilege('gem_dev_myrtle_reader',t.oid,'INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER'))
    THEN RAISE EXCEPTION 'Group reader has unexpected write privileges'; END IF;
END $$;
COMMIT;
\echo DEV READERS READY: gem_dev_registry_reader and gem_dev_myrtle_reader. Group remains PROVISIONING. No PROD accessed.
