-- Independent control-plane schema. Never run this migration against a group database.
DO $$
BEGIN
    IF current_database() NOT IN ('gem_system_dev', 'gem_system_e2e_test', 'gem_system')
       OR to_regclass('public.trip') IS NOT NULL
       OR to_regclass('public.player') IS NOT NULL
       OR to_regclass('public.flyway_schema_history') IS NOT NULL THEN
        RAISE EXCEPTION 'System registry migration requires a dedicated system database.';
    END IF;
END $$;

CREATE TABLE public.gem_group (
    group_id uuid PRIMARY KEY,
    slug varchar(63) NOT NULL UNIQUE,
    display_name varchar(150) NOT NULL,
    status varchar(20) NOT NULL DEFAULT 'PROVISIONING',
    -- An opaque deployment configuration/secret reference, never a JDBC URL or password.
    connection_ref varchar(128) UNIQUE,
    expected_database_name varchar(63) UNIQUE,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT gem_group_slug_format CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    CONSTRAINT gem_group_display_name_present CHECK (length(btrim(display_name)) > 0),
    CONSTRAINT gem_group_status_check CHECK (status IN ('PROVISIONING','ACTIVE','SUSPENDED')),
    CONSTRAINT gem_group_connection_ref_format CHECK (
        connection_ref IS NULL OR connection_ref ~ '^[a-zA-Z0-9][a-zA-Z0-9_-]{0,127}$'
    ),
    CONSTRAINT gem_group_database_name_format CHECK (
        expected_database_name IS NULL OR (
            expected_database_name ~ '^[a-z][a-z0-9_]{0,62}$'
            AND expected_database_name !~ '^gem_system($|_)'
            AND expected_database_name NOT IN ('postgres','template0','template1')
        )
    ),
    CONSTRAINT gem_group_connection_pair CHECK ((connection_ref IS NULL) = (expected_database_name IS NULL)),
    CONSTRAINT gem_group_active_requires_connection CHECK (status <> 'ACTIVE' OR connection_ref IS NOT NULL)
);

CREATE TABLE public.gem_admin_user (
    admin_user_id uuid PRIMARY KEY,
    identity_issuer varchar(512) NOT NULL,
    identity_subject varchar(255) NOT NULL,
    display_name varchar(150) NOT NULL,
    email varchar(320),
    active boolean NOT NULL DEFAULT true,
    system_admin boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    -- Issuer + subject is the identity. Email is descriptive, not an authorization key.
    CONSTRAINT gem_admin_identity_unique UNIQUE (identity_issuer, identity_subject),
    CONSTRAINT gem_admin_issuer_present CHECK (identity_issuer = btrim(identity_issuer) AND length(identity_issuer) > 0),
    CONSTRAINT gem_admin_subject_present CHECK (identity_subject = btrim(identity_subject) AND length(identity_subject) > 0),
    CONSTRAINT gem_admin_display_name_present CHECK (length(btrim(display_name)) > 0)
);

CREATE TABLE public.gem_group_commissioner (
    group_id uuid NOT NULL REFERENCES public.gem_group(group_id) ON DELETE RESTRICT,
    admin_user_id uuid NOT NULL REFERENCES public.gem_admin_user(admin_user_id) ON DELETE RESTRICT,
    assigned_by_admin_user_id uuid NOT NULL REFERENCES public.gem_admin_user(admin_user_id) ON DELETE RESTRICT,
    assigned_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (group_id, admin_user_id)
);

CREATE INDEX gem_group_commissioner_user_idx ON public.gem_group_commissioner(admin_user_id);
