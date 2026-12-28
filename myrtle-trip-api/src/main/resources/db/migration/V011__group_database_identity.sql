-- Schema only. Provision the UUID independently from the system registry.
-- Ordinary single-group startup may use an empty marker; routed work must not.
DO $$
BEGIN
    IF current_database() ~ '^gem_system($|_)'
        OR to_regclass('public.flyway_system_schema_history') IS NOT NULL
        OR to_regclass('public.gem_group') IS NOT NULL
        OR to_regclass('public.trip') IS NULL
        OR to_regclass('public.player') IS NULL THEN
        RAISE EXCEPTION 'Group identity migration requires a group database.';
    END IF;
END $$;

CREATE TABLE public.gem_group_identity (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    group_id uuid NOT NULL
);

REVOKE ALL ON TABLE public.gem_group_identity FROM PUBLIC;
