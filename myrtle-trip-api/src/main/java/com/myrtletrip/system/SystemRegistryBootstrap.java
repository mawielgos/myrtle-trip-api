package com.myrtletrip.system;

import org.flywaydb.core.Flyway;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Explicit local-only provisioning command, not a Spring bean and not a server.
 * The regular GEM application does not connect to the system database at this stage.
 */
public final class SystemRegistryBootstrap {
    static final String SYSTEM_DB = "gem_system_dev";
    static final String HISTORY_TABLE = "flyway_system_schema_history";
    static final UUID FIRST_GROUP_ID = UUID.fromString("ee3846bb-5b7f-4988-bc87-bb071b728424");
    private static final Pattern LOCAL_DEV_URL = Pattern.compile(
            "jdbc:postgresql://(?:localhost|127\\.0\\.0\\.1):([1-9][0-9]{0,4})/gem_system_dev");

    private SystemRegistryBootstrap() {}

    record Target(String url, String username, String password) {
        @Override
        public String toString() {
            return "Target[database=" + SYSTEM_DB + ", credentials=redacted]";
        }
    }

    static Target localDevTarget(Map<String, String> env) {
        String url = env.getOrDefault("GEM_SYSTEM_DB_URL", "");
        var matcher = LOCAL_DEV_URL.matcher(url);
        if (!matcher.matches() || Integer.parseInt(matcher.group(1)) > 65535) {
            throw new IllegalArgumentException(
                    "System registry bootstrap requires a local JDBC URL ending in /gem_system_dev (no URL parameters).");
        }
        String username = env.getOrDefault("GEM_SYSTEM_DB_USERNAME", "");
        String password = env.getOrDefault("GEM_SYSTEM_DB_PASSWORD", "");
        if (!"myrtle_app".equals(username) || password.isBlank()) {
            throw new IllegalArgumentException("Set the local system database username (myrtle_app) and password.");
        }
        return new Target(url, username, password);
    }

    public static void main(String[] args) throws SQLException {
        if (args.length != 1 || !"--bootstrap-dev".equals(args[0])) {
            throw new IllegalArgumentException("Explicit --bootstrap-dev argument required. No server will be started.");
        }
        Target target = localDevTarget(System.getenv());
        verifyDatabaseIdentity(target);

        Flyway flyway = Flyway.configure()
                .dataSource(target.url(), target.username(), target.password())
                .locations("classpath:db/system-migration")
                .defaultSchema("public")
                .schemas("public")
                .table(HISTORY_TABLE)
                .baselineOnMigrate(false)
                .cleanDisabled(true)
                .validateOnMigrate(true)
                .outOfOrder(false)
                .load();
        flyway.migrate();
        flyway.validate();

        seedInitialGroup(target);
        verifyRegistryConstraints(target);
        System.out.println("SYSTEM REGISTRY READY: gem_system_dev");
        System.out.println("System Flyway version: " + flyway.info().current().getVersion());
        System.out.println("Myrtle Beach | myrtle-beach | PROVISIONING | myrtle_trip");
        System.out.println("Verified role combinations, multiple groups/commissioners, unique identity and database constraints.");
        System.out.println("Committed registry rows: 1 group, 0 administrator accounts, 0 Commissioner assignments.");
        System.out.println("Existing GEM DEV/PROD and their V010 histories have not been accessed or changed.");
    }

    private static Connection connect(Target target) throws SQLException {
        return DriverManager.getConnection(target.url(), target.username(), target.password());
    }

    private static void verifyDatabaseIdentity(Target target) throws SQLException {
        try (var connection = connect(target);
             var statement = connection.createStatement();
             var rows = statement.executeQuery("""
                     SELECT current_database(),
                         to_regclass('public.trip') IS NOT NULL,
                         to_regclass('public.player') IS NOT NULL,
                         to_regclass('public.flyway_schema_history') IS NOT NULL
                     """)) {
            if (!rows.next() || !SYSTEM_DB.equals(rows.getString(1)) ||
                    rows.getBoolean(2) || rows.getBoolean(3) || rows.getBoolean(4)) {
                throw new IllegalStateException("Refusing system migration: database identity or tenant schema differs.");
            }
        }
    }

    private static void seedInitialGroup(Target target) throws SQLException {
        try (var connection = connect(target)) {
            connection.setAutoCommit(false);
            try {
                try (var statement = connection.createStatement()) {
                    statement.execute("LOCK TABLE public.gem_group, public.gem_admin_user, public.gem_group_commissioner IN SHARE ROW EXCLUSIVE MODE");
                }
                require(count(connection, "SELECT count(*) FROM public.gem_admin_user") == 0 &&
                        count(connection, "SELECT count(*) FROM public.gem_group_commissioner") == 0,
                        "Initial bootstrap must not run on a registry containing administrative identities.");
                if (count(connection, "SELECT count(*) FROM public.gem_group") == 0) {
                    execute(connection, """
                            INSERT INTO public.gem_group
                                (group_id, slug, display_name, status, connection_ref, expected_database_name)
                            VALUES (?, 'myrtle-beach', 'Myrtle Beach', 'PROVISIONING', 'myrtle-beach-dev', 'myrtle_trip')
                            """, FIRST_GROUP_ID);
                }
                require(count(connection, "SELECT count(*) FROM public.gem_group") == 1 &&
                        count(connection, """
                                SELECT count(*) FROM public.gem_group
                                WHERE group_id=? AND slug='myrtle-beach' AND display_name='Myrtle Beach'
                                  AND status='PROVISIONING' AND connection_ref='myrtle-beach-dev'
                                  AND expected_database_name='myrtle_trip'
                                """, FIRST_GROUP_ID) == 1,
                        "Registry already contains a different group; no changes committed.");
                connection.commit();
            } catch (SQLException | RuntimeException ex) {
                connection.rollback();
                throw ex;
            }
        }
    }

    /**
     * Exercise the actual PostgreSQL constraints with temporary synthetic rows, all rolled back.
     * No credentials, administrator accounts or additional groups survive this check.
     */
    private static void verifyRegistryConstraints(Target target) throws SQLException {
        try (var connection = connect(target)) {
            connection.setAutoCommit(false);
            try {
                UUID admin = UUID.randomUUID();
                UUID commissioner = UUID.randomUUID();
                UUID secondGroup = UUID.randomUUID();
                String subject = admin.toString();
                String verificationSlug = "verify-" + secondGroup;
                execute(connection, """
                        INSERT INTO public.gem_admin_user
                            (admin_user_id, identity_issuer, identity_subject, display_name, system_admin)
                        VALUES (?, 'urn:gem:schema-verification', ?, 'Schema check admin', true)
                        """, admin, subject);
                execute(connection, """
                        INSERT INTO public.gem_admin_user
                            (admin_user_id, identity_issuer, identity_subject, display_name)
                        VALUES (?, 'urn:gem:schema-verification', ?, 'Schema check commissioner')
                        """, commissioner, commissioner.toString());
                execute(connection, """
                        INSERT INTO public.gem_group(group_id, slug, display_name)
                        VALUES (?, ?, 'Temporary schema verification')
                        """, secondGroup, verificationSlug);

                String assign = """
                        INSERT INTO public.gem_group_commissioner(group_id, admin_user_id, assigned_by_admin_user_id)
                        VALUES (?, ?, ?)
                        """;
                execute(connection, assign, FIRST_GROUP_ID, admin, admin);
                execute(connection, assign, secondGroup, admin, admin);
                execute(connection, assign, FIRST_GROUP_ID, commissioner, admin);
                require(count(connection, "SELECT count(*) FROM public.gem_group_commissioner WHERE admin_user_id=?", admin) == 2 &&
                        count(connection, "SELECT count(*) FROM public.gem_group_commissioner WHERE group_id=?", FIRST_GROUP_ID) == 2 &&
                        count(connection, "SELECT count(*) FROM public.gem_admin_user WHERE admin_user_id=? AND system_admin", admin) == 1 &&
                        count(connection, "SELECT count(*) FROM public.gem_admin_user WHERE admin_user_id=? AND NOT system_admin", commissioner) == 1,
                        "Additive roles/multiple groups verification failed.");

                expectConstraint(connection, "23505", assign, FIRST_GROUP_ID, admin, admin);
                expectConstraint(connection, "23503", assign, UUID.randomUUID(), admin, admin);
                expectConstraint(connection, "23505", """
                        INSERT INTO public.gem_admin_user
                            (admin_user_id, identity_issuer, identity_subject, display_name)
                        VALUES (?, 'urn:gem:schema-verification', ?, 'Duplicate identity')
                        """, UUID.randomUUID(), subject);
                expectConstraint(connection, "23505", """
                        INSERT INTO public.gem_group(group_id, slug, display_name)
                        VALUES (?, 'myrtle-beach', 'Duplicate group')
                        """, UUID.randomUUID());
                expectConstraint(connection, "23514", """
                        INSERT INTO public.gem_group(group_id, slug, display_name, status)
                        VALUES (?, 'invalid-active', 'Invalid active group', 'ACTIVE')
                        """, UUID.randomUUID());
                expectConstraint(connection, "23514", """
                        INSERT INTO public.gem_group(group_id, slug, display_name, connection_ref, expected_database_name)
                        VALUES (?, 'invalid-system-db', 'Invalid system DB', 'verify-system', 'gem_system_dev')
                        """, UUID.randomUUID());
                expectConstraint(connection, "23505", """
                        INSERT INTO public.gem_group(group_id, slug, display_name, connection_ref, expected_database_name)
                        VALUES (?, 'duplicate-db', 'Duplicate DB', 'verify-other', 'myrtle_trip')
                        """, UUID.randomUUID());
            } finally {
                connection.rollback();
            }
        }
        try (var connection = connect(target)) {
            require(count(connection, "SELECT count(*) FROM public.gem_group") == 1 &&
                    count(connection, "SELECT count(*) FROM public.gem_admin_user") == 0 &&
                    count(connection, "SELECT count(*) FROM public.gem_group_commissioner") == 0,
                    "Temporary registry verification rows did not roll back or registry was concurrently changed.");
        }
    }

    private static void expectConstraint(Connection connection, String expectedState, String sql, Object... parameters)
            throws SQLException {
        Savepoint savepoint = connection.setSavepoint();
        try {
            execute(connection, sql, parameters);
        } catch (SQLException ex) {
            connection.rollback(savepoint);
            if (!expectedState.equals(ex.getSQLState())) throw ex;
            connection.releaseSavepoint(savepoint);
            return;
        }
        connection.rollback(savepoint);
        connection.releaseSavepoint(savepoint);
        throw new IllegalStateException("Expected registry constraint SQLSTATE " + expectedState + " was not enforced.");
    }

    private static int count(Connection connection, String sql, Object... parameters) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(statement, parameters);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) throw new SQLException("Registry verification query returned no rows.");
                return rows.getInt(1);
            }
        }
    }

    private static void execute(Connection connection, String sql, Object... parameters) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(statement, parameters);
            statement.executeUpdate();
        }
    }

    private static void bind(PreparedStatement statement, Object... parameters) throws SQLException {
        for (int i = 0; i < parameters.length; i++) statement.setObject(i + 1, parameters[i]);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
