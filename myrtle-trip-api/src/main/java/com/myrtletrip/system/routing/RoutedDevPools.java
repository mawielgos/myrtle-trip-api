package com.myrtletrip.system.routing;

import com.myrtletrip.system.security.DevMfaPolicy;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

/**
 * Local authenticated administration. Owns distinct pools, but exposes ONLY the scoped
 * group datasource as a Spring DataSource bean (via RoutedDevConfiguration).
 * Registry administration uses a separate restricted writer, never the group datasource.
 * No ordinary datasource fallback, startup migration, or default group.
 */
public final class RoutedDevPools implements AutoCloseable {
    public static final String REGISTRY_DB = "gem_system_dev";
    public static final String GROUP_DB = "myrtle_trip";
    public static final String GROUP_SLUG = "myrtle-beach";
    public static final String REGISTRY_USER = "gem_dev_registry_reader";
    public static final String REGISTRY_WRITER = "gem_dev_registry_writer";
    public static final String PARTICIPANT_USER = "gem_dev_myrtle_reader";
    public static final String GROUP_USER = "gem_dev_myrtle_writer";
    public static final UUID GROUP_ID = UUID.fromString("ee3846bb-5b7f-4988-bc87-bb071b728424");
    static final String CONNECTION_REF = "myrtle-beach-dev";
    private final HikariDataSource registry;
    private final HikariDataSource group;
    private final HikariDataSource registryWriter;
    private final HikariDataSource participant;
    private final ScopedGroupDataSource scoped;

    public RoutedDevPools(String registryPassword, String groupPassword, String registryWriterPassword, String participantPassword, DevMfaPolicy mfaPolicy) throws SQLException {
        HikariDataSource r = null, g = null, w = null, p = null;
        try {
            require(registryPassword != null && !registryPassword.isBlank()
                    && groupPassword != null && !groupPassword.isBlank()
                    && registryWriterPassword != null && !registryWriterPassword.isBlank()
                    && participantPassword != null && !participantPassword.isBlank(),
                    "All four dedicated DEV runtime credentials are required.");
            r = pool(REGISTRY_DB, REGISTRY_USER, registryPassword);
            g = pool(GROUP_DB, GROUP_USER, groupPassword);
            w = pool(REGISTRY_DB, REGISTRY_WRITER, registryWriterPassword);
            try (var c = r.getConnection()) {
                verifyReader(c, REGISTRY_DB, REGISTRY_USER);
                verifyRegistryMapping(c);
            }
            try (var c = g.getConnection()) {
                verifyWriter(c);
                GroupDatabaseIdentity.verify(c, GROUP_DB, GROUP_ID);
            }
            validate(r, true);
            try (var c = w.getConnection()) { verifyRegistryWriter(c); }
            validate(g, false);
            p = pool(GROUP_DB, PARTICIPANT_USER, participantPassword);
            try (var c = p.getConnection()) {
                verifyReader(c, GROUP_DB, PARTICIPANT_USER);
                GroupDatabaseIdentity.verify(c, GROUP_DB, GROUP_ID);
            }
            participant = p;
            registry = r;
            registryWriter = w;
            group = g;
            scoped = new ScopedGroupDataSource(new GroupDatabaseRouter(registry, REGISTRY_DB,
                    Map.of(CONNECTION_REF, new GroupDatabaseRouter.GroupPool(GROUP_ID, GROUP_DB, group)), mfaPolicy));
        } catch (SQLException | RuntimeException | Error failure) {
            if (p != null) p.close();
            if (w != null) w.close();
            if (g != null) g.close();
            if (r != null) r.close();
            throw failure;
        }
    }

    public DataSource registry() { return registry; }
    public DataSource registryWriter() { return registryWriter; }
    public SecureParticipantReader participantReader() { return new SecureParticipantReader(registry, participant); }
    // Only this preconfigured group passed startup physical identity and V011
    // validation. Every subsequent group request rechecks identity in the router.
    public boolean configuredGroup(UUID id, String ref, String db) {
        return GROUP_ID.equals(id) && CONNECTION_REF.equals(ref) && GROUP_DB.equals(db);
    }
    public ScopedGroupDataSource scoped() { return scoped; }

    private static HikariDataSource pool(String db, String user, String password) {
        var config = new HikariConfig();
        config.setJdbcUrl("jdbc:postgresql://127.0.0.1:5432/" + db);
        config.setUsername(user);
        config.setPassword(password);
        config.setPoolName("gem-runtime-" + user);
        config.setReadOnly(REGISTRY_USER.equals(user) || PARTICIPANT_USER.equals(user));
        config.setMaximumPoolSize(REGISTRY_DB.equals(db) ? 4 : 8);
        config.setMinimumIdle(0);
        config.setConnectionTimeout(5000);
        config.setInitializationFailTimeout(5000);
        return new HikariDataSource(config);
    }

    // Verify actual physical identity, privileges and read-only scope before
    // the HTTP server or persistence unit is usable. No schema modifications.
    // CASE guards each object-specific privilege function from other catalog
    // objects; PostgreSQL can reorder conditions joined with AND.
    static void verifyReader(Connection c, String db, String user) throws SQLException {
        require(c.isReadOnly(), "DEV runtime pool must be read-only.");
        try (var statement = c.createStatement();
             var rows = statement.executeQuery("""
                     SELECT current_database(), current_user,
                            NOT (r.rolsuper OR r.rolcreatedb OR r.rolcreaterole OR
                                 r.rolreplication OR r.rolbypassrls),
                            NOT EXISTS (SELECT 1 FROM pg_auth_members m WHERE m.member=r.oid),
                            NOT has_schema_privilege(current_user, 'public', 'CREATE')
                                AND NOT has_database_privilege(current_user,current_database(),'CREATE'),
                            NOT EXISTS (
                                SELECT 1 FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace
                                WHERE CASE WHEN n.nspname='public' AND t.relkind IN ('r','p','v','m','f')
                                  THEN (t.relowner=r.oid OR has_table_privilege(current_user,t.oid,'INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')
                                     OR has_any_column_privilege(current_user,t.oid,'INSERT,UPDATE,REFERENCES'))
                                  ELSE false END)
                     FROM pg_roles r WHERE r.rolname=current_user
                     """)) {
            require(rows.next() && db.equals(rows.getString(1)) && user.equals(rows.getString(2))
                    && rows.getBoolean(3) && rows.getBoolean(4) && rows.getBoolean(5)
                    && rows.getBoolean(6) && !rows.next(),
                    "Unexpected database or privileged runtime reader.");
        }
    }

    static void verifyWriter(Connection c) throws SQLException {
        require(!c.isReadOnly(), "DEV group runtime pool must permit writes.");
        try (var statement = c.createStatement();
             var rows = statement.executeQuery("""
                     SELECT current_database(), current_user,
                            NOT (r.rolsuper OR r.rolcreatedb OR r.rolcreaterole OR
                                 r.rolreplication OR r.rolbypassrls),
                            NOT EXISTS (SELECT 1 FROM pg_auth_members m WHERE m.member=r.oid),
                            NOT has_schema_privilege(current_user, 'public', 'CREATE')
                              AND NOT has_database_privilege(current_user,current_database(),'CREATE'),
                            shobj_description(r.oid,'pg_authid')='GEM local secure DEV group writer',

                            (SELECT count(*) FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace
                             WHERE n.nspname='public' AND t.relkind='r'
                               AND t.relname::text = ANY (business.names)) = 39,
                            NOT EXISTS (
                                SELECT 1 FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace
                                WHERE CASE WHEN n.nspname='public' AND t.relkind IN ('r','p','v','m','f')
                                THEN (has_table_privilege(current_user,t.oid,'TRUNCATE,REFERENCES,TRIGGER')
                                     OR t.relowner=r.oid
                                     OR CASE WHEN t.relname::text = ANY (business.names)
                                          THEN NOT (has_table_privilege(current_user,t.oid,'SELECT')
                                            AND has_table_privilege(current_user,t.oid,'INSERT')
                                            AND has_table_privilege(current_user,t.oid,'UPDATE')
                                            AND has_table_privilege(current_user,t.oid,'DELETE'))
                                          ELSE has_table_privilege(current_user,t.oid,'INSERT,UPDATE,DELETE')
                                            OR has_any_column_privilege(current_user,t.oid,'INSERT,UPDATE')
                                        END)
                                ELSE false END),
                            NOT EXISTS (
                                SELECT 1 FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace
                                WHERE CASE WHEN n.nspname='public' AND t.relkind='S'
                                  THEN (t.relowner=r.oid OR NOT has_sequence_privilege(current_user,t.oid,'USAGE')
                                    OR has_sequence_privilege(current_user,t.oid,'UPDATE'))
                                  ELSE false END)
                     FROM pg_roles r CROSS JOIN (SELECT ARRAY['contest_result', 'course', 'course_hole', 'course_tee', 'course_tee_combo_hole', 'grouping', 'grouping_player', 'hole_score', 'player', 'player_winnings', 'prize_schedule', 'prize_schedule_payout', 'prize_winning', 'round', 'round_correction_log', 'round_event', 'round_hole_score', 'round_scramble_seed_round', 'round_team', 'round_team_exception', 'round_team_player', 'round_tee', 'round_tee_hole', 'score_history_entry', 'scorecard', 'team', 'team_hole_score', 'team_player', 'trip', 'trip_bill_inventory', 'trip_daily_update_delivery', 'trip_participant_portal', 'trip_participant_portal_round', 'trip_planned_round', 'trip_planned_round_event', 'trip_player', 'trip_player_payout_status', 'trip_tournament', 'trip_tournament_round'] AS names) business
                     WHERE r.rolname=current_user
                     """)) {
            require(rows.next() && GROUP_DB.equals(rows.getString(1)) && GROUP_USER.equals(rows.getString(2))
                    && rows.getBoolean(3) && rows.getBoolean(4) && rows.getBoolean(5)
                    && rows.getBoolean(6) && rows.getBoolean(7) && rows.getBoolean(8)
                    && rows.getBoolean(9) && !rows.next(),
                    "Unexpected database or group writer privileges. Provision the dedicated DEV writer.");
        }
    }

    static void verifyRegistryWriter(Connection c) throws SQLException {
        require(!c.isReadOnly(), "System administration writer must permit writes.");
        try (var statement = c.createStatement();
             var rows = statement.executeQuery("""
                     SELECT current_database(),current_user,
                         NOT (r.rolsuper OR r.rolcreatedb OR r.rolcreaterole OR r.rolreplication OR r.rolbypassrls)
                         AND NOT EXISTS (SELECT 1 FROM pg_auth_members m WHERE m.member=r.oid)
                         AND NOT has_schema_privilege(current_user,'public','CREATE')
                         AND NOT has_database_privilege(current_user,current_database(),'CREATE')
                         AND shobj_description(r.oid,'pg_authid')='GEM local secure DEV registry writer',
                         NOT EXISTS (
                            SELECT 1 FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace
                            WHERE CASE WHEN n.nspname='public' AND t.relkind IN ('r','p','v','m','f')
                            THEN (t.relowner=r.oid OR has_table_privilege(current_user,t.oid,'TRUNCATE,REFERENCES,TRIGGER')
                               OR (t.relname <> 'gem_group_commissioner' AND has_table_privilege(current_user,t.oid,'DELETE'))
                               OR (t.relname NOT IN ('gem_group','gem_admin_user','gem_group_commissioner',
                                    'gem_admin_access_request','gem_system_audit') AND
                                    (has_table_privilege(current_user,t.oid,'INSERT,UPDATE')
                                    OR has_any_column_privilege(current_user,t.oid,'INSERT,UPDATE'))))
                            ELSE false END),
                         NOT has_column_privilege(current_user,'public.gem_group','connection_ref','INSERT,UPDATE')
                         AND NOT has_column_privilege(current_user,'public.gem_group','expected_database_name','INSERT,UPDATE')
                         AND NOT has_column_privilege(current_user,'public.gem_group','group_id','UPDATE')
                         AND NOT has_column_privilege(current_user,'public.gem_group','slug','UPDATE')
                         AND NOT has_column_privilege(current_user,'public.gem_admin_user','identity_issuer','UPDATE')
                         AND NOT has_column_privilege(current_user,'public.gem_admin_user','identity_subject','UPDATE')
                         AND NOT has_column_privilege(current_user,'public.gem_admin_user','admin_user_id','UPDATE')
                         AND NOT has_column_privilege(current_user,'public.gem_admin_user','email','UPDATE')
                         AND NOT has_column_privilege(current_user,'public.gem_admin_access_request','request_id','UPDATE')
                         AND NOT has_column_privilege(current_user,'public.gem_admin_access_request','verified_email','UPDATE')
                         AND NOT has_column_privilege(current_user,'public.gem_admin_access_request','display_name','UPDATE')
                         AND NOT has_column_privilege(current_user,'public.gem_admin_access_request','identity_issuer','UPDATE')
                         AND NOT has_column_privilege(current_user,'public.gem_admin_access_request','identity_subject','UPDATE')
                         AND NOT has_any_column_privilege(current_user,'public.gem_system_audit','UPDATE')
                         AND NOT has_any_column_privilege(current_user,'public.gem_group_commissioner','UPDATE'),
                         has_table_privilege(current_user,'public.gem_group','SELECT')
                         AND has_table_privilege(current_user,'public.gem_admin_user','SELECT')
                         AND has_table_privilege(current_user,'public.gem_group_commissioner','SELECT')
                         AND has_table_privilege(current_user,'public.gem_group_commissioner','INSERT')
                         AND has_table_privilege(current_user,'public.gem_group_commissioner','DELETE')
                         AND has_table_privilege(current_user,'public.gem_admin_access_request','SELECT')
                         AND has_table_privilege(current_user,'public.gem_system_audit','SELECT')
                         AND has_table_privilege(current_user,'public.gem_system_audit','INSERT')
                         AND has_column_privilege(current_user,'public.gem_group','display_name','INSERT')
                         AND has_column_privilege(current_user,'public.gem_group','status','UPDATE')
                         AND has_column_privilege(current_user,'public.gem_admin_user','system_admin','UPDATE')
                         AND has_column_privilege(current_user,'public.gem_admin_access_request','status','UPDATE')
                     FROM pg_roles r WHERE r.rolname=current_user
                     """)) {
            require(rows.next() && REGISTRY_DB.equals(rows.getString(1)) && REGISTRY_WRITER.equals(rows.getString(2))
                    && rows.getBoolean(3) && rows.getBoolean(4) && rows.getBoolean(5) && rows.getBoolean(6)
                    && !rows.next(), "Unexpected registry writer identity or privileges.");
        }
    }

    static void verifyRegistryMapping(Connection c) throws SQLException {
        try (var statement = c.createStatement();
             var rows = statement.executeQuery("""
                     SELECT group_id, slug, status, connection_ref, expected_database_name
                     FROM public.gem_group WHERE group_id='ee3846bb-5b7f-4988-bc87-bb071b728424'::uuid
                     """)) {
            require(rows.next() && GROUP_ID.equals(rows.getObject(1, UUID.class))
                            && GROUP_SLUG.equals(rows.getString(2))
                            && java.util.Set.of("PROVISIONING","ACTIVE","SUSPENDED").contains(rows.getString(3))
                            && CONNECTION_REF.equals(rows.getString(4))
                            && GROUP_DB.equals(rows.getString(5)) && !rows.next(),
                    "Unexpected local registry mapping; no default group will be used.");
        }
    }

    private static void validate(DataSource pool, boolean system) {
        Flyway flyway = Flyway.configure()
                .dataSource(pool)
                .locations(system ? "classpath:db/system-migration" : "classpath:db/migration")
                .table(system ? "flyway_system_schema_history" : "flyway_schema_history")
                .cleanDisabled(true)
                .load();
        flyway.validate();
        var current = flyway.info().current();
        require(current != null && MigrationVersion.fromVersion(system ? "002" : "011").equals(current.getVersion()),
                "Unexpected Flyway schema version; runtime will not migrate.");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    @Override public void close() {
        participant.close();
        registryWriter.close();
        group.close();
        registry.close();
    }
}
