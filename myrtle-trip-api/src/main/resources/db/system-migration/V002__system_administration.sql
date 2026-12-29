-- Control plane only. Existing group schemas and V001 registry records unchanged.
DO $$
BEGIN
    IF current_database() NOT IN ('gem_system_dev','gem_system_e2e_test','gem_system')
       OR to_regclass('public.trip') IS NOT NULL
       OR to_regclass('public.player') IS NOT NULL
       OR to_regclass('public.flyway_schema_history') IS NOT NULL
       OR to_regclass('public.gem_admin_user') IS NULL THEN
        RAISE EXCEPTION 'System administration migration requires the dedicated V001 registry.';
    END IF;
END $$;

CREATE TABLE public.gem_admin_access_request (
    request_id uuid PRIMARY KEY,
    identity_issuer varchar(512) NOT NULL,
    identity_subject varchar(255) NOT NULL,
    verified_email varchar(320) NOT NULL,
    display_name varchar(150) NOT NULL,
    status varchar(12) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING','APPROVED','REJECTED')),
    requested_at timestamptz NOT NULL DEFAULT now(),
    decided_at timestamptz,
    decided_by uuid REFERENCES public.gem_admin_user(admin_user_id) ON DELETE RESTRICT,
    UNIQUE (identity_issuer, identity_subject),
    CHECK (length(btrim(display_name)) > 0),
    CHECK ((status='PENDING' AND decided_at IS NULL AND decided_by IS NULL)
        OR (status<>'PENDING' AND decided_at IS NOT NULL AND decided_by IS NOT NULL))
);

CREATE TABLE public.gem_system_audit (
    audit_id uuid PRIMARY KEY,
    actor_id uuid NOT NULL REFERENCES public.gem_admin_user(admin_user_id) ON DELETE RESTRICT,
    action varchar(40) NOT NULL,
    target_id uuid NOT NULL,
    summary varchar(1000) NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX gem_system_audit_time_idx ON public.gem_system_audit(occurred_at DESC);
