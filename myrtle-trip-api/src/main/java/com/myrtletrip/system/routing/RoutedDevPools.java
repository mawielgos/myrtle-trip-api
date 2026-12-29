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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.ArrayList;
import java.util.function.Function;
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
    private final List<HikariDataSource> extraPools;
    private final Map<String, GroupDatabaseRouter.GroupPool> groupPools;
    private final Map<String, GroupDatabaseRouter.GroupPool> participantPools;
    private final List<DevGroupSlot> slots;

    public RoutedDevPools(String registryPassword, String groupPassword, String registryWriterPassword, String participantPassword, DevMfaPolicy mfaPolicy) throws SQLException {
        this(registryPassword, groupPassword, registryWriterPassword, participantPassword, mfaPolicy, List.of(), key -> null);
    }

    public RoutedDevPools(String registryPassword, String groupPassword, String registryWriterPassword,
                          String participantPassword, DevMfaPolicy mfaPolicy, List<DevGroupSlot> slots,
                          Function<String, String> secrets) throws SQLException {
        this.slots = List.copyOf(slots);
        require(this.slots.stream().distinct().count() == this.slots.size(), "Duplicate DEV database slot.");
        HikariDataSource r = null, g = null, w = null, p = null;
        var extras = new ArrayList<HikariDataSource>();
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
            try (var c = w.getConnection()) { verifyRegistryWriter(c, !slots.isEmpty()); }
            validate(g, false);
            p = pool(GROUP_DB, PARTICIPANT_USER, participantPassword, true);
            try (var c = p.getConnection()) {
                verifyReader(c, GROUP_DB, PARTICIPANT_USER);
                GroupDatabaseIdentity.verify(c, GROUP_DB, GROUP_ID);
            }
            participant = p;
            registry = r;
            registryWriter = w;
            group = g;
            var writers = new LinkedHashMap<String, GroupDatabaseRouter.GroupPool>();
            var readers = new LinkedHashMap<String, GroupDatabaseRouter.GroupPool>();
            writers.put(CONNECTION_REF, new GroupDatabaseRouter.GroupPool(GROUP_ID, GROUP_DB, group));
            readers.put(CONNECTION_REF, new GroupDatabaseRouter.GroupPool(GROUP_ID, GROUP_DB, participant));
            for (var slot : this.slots) {
                String writerPassword = secrets.apply(slot.passwordKey(false));
                String readerPassword = secrets.apply(slot.passwordKey(true));
                require(writerPassword != null && !writerPassword.isBlank() && readerPassword != null
                        && !readerPassword.isBlank() && !writerPassword.equals(readerPassword),
                        "Distinct dedicated DEV slot passwords are required.");
                var writer = pool(slot.database(), slot.writer(), writerPassword, false);
                extras.add(writer);
                try (var c = writer.getConnection()) {
                    verifyWriter(c, slot.database(), slot.writer());
                    GroupDatabaseIdentity.verify(c, slot.database(), slot.id());
                }
                validate(writer, false);
                var reader = pool(slot.database(), slot.reader(), readerPassword, true);
                extras.add(reader);
                try (var c = reader.getConnection()) {
                    verifyReader(c, slot.database(), slot.reader());
                    GroupDatabaseIdentity.verify(c, slot.database(), slot.id());
                }
                // Unclaimed slots must be blank; never attach a previously populated database.
                try (var c = r.getConnection(); var q = c.prepareStatement(
                        "SELECT group_id,connection_ref,expected_database_name FROM public.gem_group WHERE group_id=? OR connection_ref=? OR expected_database_name=?")) {
                    q.setObject(1, slot.id()); q.setString(2, slot.ref()); q.setString(3, slot.database());
                    try (var rows = q.executeQuery()) {
                        if (rows.next()) {
                            require(slot.id().equals(rows.getObject(1,UUID.class)) && slot.ref().equals(rows.getString(2))
                                    && slot.database().equals(rows.getString(3)) && !rows.next(), "DEV slot mapping conflict.");
                        } else verifyEmptySlot(writer);
                    }
                }
                writers.put(slot.ref(), new GroupDatabaseRouter.GroupPool(slot.id(), slot.database(), writer));
                readers.put(slot.ref(), new GroupDatabaseRouter.GroupPool(slot.id(), slot.database(), reader));
            }
            try (var c = r.getConnection(); var q = c.createStatement(); var rows = q.executeQuery("""
                    SELECT group_id,connection_ref,expected_database_name FROM public.gem_group
                    WHERE connection_ref LIKE 'gem-dev-slot-%'
                    """)) {
                while (rows.next()) {
                    var configured = writers.get(rows.getString(2));
                    require(configured != null && configured.groupId().equals(rows.getObject(1,UUID.class))
                            && configured.databaseName().equals(rows.getString(3)),
                            "A claimed DEV database slot is missing from startup configuration.");
                }
            }
            extraPools = List.copyOf(extras);
            groupPools = Map.copyOf(writers);
            participantPools = Map.copyOf(readers);
            scoped = new ScopedGroupDataSource(new GroupDatabaseRouter(registry, REGISTRY_DB, groupPools, mfaPolicy));
        } catch (SQLException | RuntimeException | Error failure) {
            extras.forEach(HikariDataSource::close);
            if (p != null) p.close();
            if (w != null) w.close();
            if (g != null) g.close();
            if (r != null) r.close();
            throw failure;
        }
    }

    public DataSource registry() { return registry; }
    public DataSource registryWriter() { return registryWriter; }
    public SecureParticipantReader participantReader() { return new SecureParticipantReader(registry, participantPools); }
    // Only these preconfigured groups passed startup physical identity and V011
    // validation. Every subsequent group request rechecks identity in the router.
    public boolean configuredGroup(UUID id, String ref, String db) {
        var pool = ref == null ? null : groupPools.get(ref);
        return pool != null && pool.groupId().equals(id) && pool.databaseName().equals(db);
    }
    public List<DevGroupSlot> slots() { return slots; }
    // Recheck an unused slot at allocation time rather than rely on startup.
    public boolean emptySlot(DevGroupSlot slot) {
        if (!slots.contains(slot)) return false;
        try {
            var pool = groupPools.get(slot.ref()).dataSource();
            try (var c = pool.getConnection()) {
                GroupDatabaseIdentity.verify(c,slot.database(),slot.id());
                verifyWriter(c,slot.database(),slot.writer());
            }
            verifyEmptySlot(pool);
            return true;
        } catch (SQLException | RuntimeException failure) { return false; }
    }
    private static void verifyEmptySlot(DataSource pool) throws SQLException {
        try (var c = pool.getConnection(); var q = c.createStatement()) {
            // Every business table must be empty, including master data and score history.
            var tables = new ArrayList<String>();
            try (var rows = q.executeQuery("""
                    SELECT relname FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace
                    WHERE n.nspname='public' AND t.relkind='r'
                      AND relname NOT IN ('gem_group_identity','flyway_schema_history')
                    """)) {
                while (rows.next()) tables.add(rows.getString(1));
            }
            require(tables.size() == 39, "Unexpected DEV slot table count.");
            for (String table : tables) {
                require(table.matches("[a-z_]+"), "Unexpected DEV slot table.");
                try (var rows = q.executeQuery("SELECT EXISTS(SELECT 1 FROM public.\"" + table + "\" LIMIT 1)")) {
                    require(rows.next() && !rows.getBoolean(1), "Unclaimed DEV slot contains business data.");
                }
            }
        }
    }
    public ScopedGroupDataSource scoped() { return scoped; }

    private static HikariDataSource pool(String db, String user, String password) {
        return pool(db, user, password, REGISTRY_USER.equals(user) || PARTICIPANT_USER.equals(user));
    }

    private static HikariDataSource pool(String db, String user, String password, boolean readOnly) {
        var config = new HikariConfig();
        config.setJdbcUrl("jdbc:postgresql://127.0.0.1:5432/" + db);
        config.setUsername(user);
        config.setPassword(password);
        config.setPoolName("gem-runtime-" + user);
        config.setReadOnly(readOnly);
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

    static void verifyWriter(Connection c) throws SQLException { verifyWriter(c, GROUP_DB, GROUP_USER); }

    static void verifyWriter(Connection c, String db, String user) throws SQLException {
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
            require(rows.next() && db.equals(rows.getString(1)) && user.equals(rows.getString(2))
                    && rows.getBoolean(3) && rows.getBoolean(4) && rows.getBoolean(5)
                    && rows.getBoolean(6) && rows.getBoolean(7) && rows.getBoolean(8)
                    && rows.getBoolean(9) && !rows.next(),
                    "Unexpected database or group writer privileges. Provision the dedicated DEV writer.");
        }
    }

    static void verifyRegistryWriter(Connection c) throws SQLException { verifyRegistryWriter(c, false); }

    static void verifyRegistryWriter(Connection c, boolean allocateSlots) throws SQLException {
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
                         NOT has_column_privilege(current_user,'public.gem_group','connection_ref','UPDATE')
                         AND NOT has_column_privilege(current_user,'public.gem_group','expected_database_name','UPDATE')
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
                         AND has_column_privilege(current_user,'public.gem_admin_access_request','status','UPDATE'),
                         has_column_privilege(current_user,'public.gem_group','connection_ref','INSERT')
                         AND has_column_privilege(current_user,'public.gem_group','expected_database_name','INSERT')
                     FROM pg_roles r WHERE r.rolname=current_user
                     """)) {
            require(rows.next() && REGISTRY_DB.equals(rows.getString(1)) && REGISTRY_WRITER.equals(rows.getString(2))
                    && rows.getBoolean(3) && rows.getBoolean(4) && rows.getBoolean(5) && rows.getBoolean(6)
                    && (!allocateSlots || rows.getBoolean(7))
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
        extraPools.forEach(HikariDataSource::close);
        participant.close();
        registryWriter.close();
        group.close();
        registry.close();
    }
}
