package com.myrtletrip.system.routing;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

/**
 * Standalone local-only exercise against three synthetic databases. No HTTP server.
 * This is NOT a production provisioning or authentication command.
 */
public final class RoutingIsolationCheck {
    static final String SYSTEM = "gem_system_e2e_test";
    static final String A = "gem_routing_a_test";
    static final String B = "gem_routing_b_test";
    static final UUID GROUP_A = UUID.fromString("a8b8c2f9-bb8c-45ac-9270-b5f645ac0101");
    static final UUID GROUP_B = UUID.fromString("a8b8c2f9-bb8c-45ac-9270-b5f645ac0102");
    static final String ISSUER = "urn:gem:routing-isolation-fixture";
    static final UUID ADMIN_ID = UUID.fromString("a8b8c2f9-bb8c-45ac-9270-b5f645ac0201");
    static final UUID COMM_A_ID = UUID.fromString("a8b8c2f9-bb8c-45ac-9270-b5f645ac0202");
    static final UUID COMM_B_ID = UUID.fromString("a8b8c2f9-bb8c-45ac-9270-b5f645ac0203");
    static final UUID DISABLED_ID = UUID.fromString("a8b8c2f9-bb8c-45ac-9270-b5f645ac0204");
    // Synthetic verified MFA evidence, used ONLY by this guarded fixture main.
    private static final GroupDatabaseRouter.Identity ADMIN = new GroupDatabaseRouter.Identity(ISSUER, "admin", true);
    private static final GroupDatabaseRouter.Identity ADMIN_WITHOUT_MFA = new GroupDatabaseRouter.Identity(ISSUER, "admin");
    private static final GroupDatabaseRouter.Identity COMM_A = new GroupDatabaseRouter.Identity(ISSUER, "commissioner-a");
    private static final GroupDatabaseRouter.Identity COMM_B = new GroupDatabaseRouter.Identity(ISSUER, "commissioner-b");
    private static final GroupDatabaseRouter.Identity DISABLED = new GroupDatabaseRouter.Identity(ISSUER, "disabled");
    private static final String REF_A = "routing-test-a";
    private static final String REF_B = "routing-test-b";

    private RoutingIsolationCheck() {}

    record Target(String database, String username, String url, String password) {
        @Override public String toString() { return "Target[database=" + database + ", credentials=redacted]"; }
    }

    static Target target(Map<String,String> environment, String database) {
        String key = switch (database) {
            case SYSTEM -> "SYSTEM";
            case A -> "A";
            case B -> "B";
            default -> throw new IllegalArgumentException("Only the three routing test databases are allowed.");
        };
        String port = environment.getOrDefault("GEM_ROUTING_DB_PORT", "");
        if (!port.matches("[1-9][0-9]{0,4}") || Integer.parseInt(port) > 65535) {
            throw new IllegalArgumentException("Explicit local routing test port required.");
        }
        String password = environment.getOrDefault("GEM_ROUTING_" + key + "_PASSWORD", "");
        if (password.isBlank()) throw new IllegalArgumentException("Missing routing test credential: " + key);
        // Fixed names and users only. Do not inherit any application JDBC configuration.
        String user = switch (key) {
            case "SYSTEM" -> "gem_routing_system_owner";
            case "A" -> "gem_routing_a_owner";
            case "B" -> "gem_routing_b_owner";
            default -> throw new IllegalStateException();
        };
        return new Target(database, user, "jdbc:postgresql://127.0.0.1:" + port + "/" + database, password);
    }

    public static void main(String[] args) throws SQLException {
        if (args.length != 1 || !"--verify-local-routing".equals(args[0])) {
            throw new IllegalArgumentException("Explicit --verify-local-routing required.");
        }
        Target system = target(System.getenv(), SYSTEM);
        Target a = target(System.getenv(), A);
        Target b = target(System.getenv(), B);
        verifyTarget(system, true);
        verifyTarget(a, false);
        verifyTarget(b, false);
        for (Target from : new Target[]{system, a, b}) {
            for (Target to : new Target[]{system, a, b}) {
                if (!from.equals(to)) verifyNoConnect(from, to);
            }
        }
        System.out.println("Verified database-specific credentials: all six cross-database connections denied.");
        migrate(system, true, null, null);
        migrate(a, false, GROUP_A, "Alpha");
        migrate(b, false, GROUP_B, "Bravo");
        seedRegistry(system);
        seedTenant(a, GROUP_A, "Alpha");
        seedTenant(b, GROUP_B, "Bravo");
        verifyProvisioning(a, GROUP_A, GROUP_B);
        verifyProvisioning(b, GROUP_B, GROUP_A);
        System.out.println("Verified V011 marker provisioning is idempotent and rejects replacement UUIDs.");

        try (var systemPool = pool(system); var aPool = pool(a); var bPool = pool(b)) {
            var pools = Map.of(
                    REF_A, new GroupDatabaseRouter.GroupPool(GROUP_A, A, aPool),
                    REF_B, new GroupDatabaseRouter.GroupPool(GROUP_B, B, bPool));
            var router = new GroupDatabaseRouter(systemPool, SYSTEM, pools);
            require("Alpha Golfer|Alpha Event".equals(router.inGroup(COMM_A, GROUP_A, RoutingIsolationCheck::readFixture)), "Alpha fixture differs.");
            require("Bravo Golfer|Bravo Event".equals(router.inGroup(COMM_B, GROUP_B, RoutingIsolationCheck::readFixture)), "Bravo fixture differs.");
            require("Alpha Golfer|Alpha Event".equals(router.inGroup(ADMIN, GROUP_A, RoutingIsolationCheck::readFixture)), "System Admin Alpha access failed.");
            require("Bravo Golfer|Bravo Event".equals(router.inGroup(ADMIN, GROUP_B, RoutingIsolationCheck::readFixture)), "System Admin Bravo access failed.");
            // Fixture admin is also a Commissioner for both groups. Absence
            // of MFA must deny BOTH paths; Commissioner-only identities still work.
            deny(() -> router.inGroup(ADMIN_WITHOUT_MFA, GROUP_A, RoutingIsolationCheck::mustNotRun));
            deny(() -> router.inGroup(ADMIN_WITHOUT_MFA, GROUP_B, RoutingIsolationCheck::mustNotRun));
            // Check a Commissioner promoted after login: the existing
            // identity without MFA may no longer route, despite assignment.
            try {
                try (var c = systemPool.getConnection()) {
                    require(execute(c, "UPDATE public.gem_admin_user SET system_admin=true WHERE admin_user_id=?", COMM_A_ID) == 1,
                            "Fixture promotion failed.");
                }
                deny(() -> router.inGroup(COMM_A, GROUP_A, RoutingIsolationCheck::mustNotRun));
                var promotedWithMfa = new GroupDatabaseRouter.Identity(ISSUER, "commissioner-a", true);
                require("Bravo Golfer|Bravo Event".equals(router.inGroup(promotedWithMfa, GROUP_B, RoutingIsolationCheck::readFixture)),
                        "Promoted fixture admin with MFA did not route.");
            } finally {
                try (var c = systemPool.getConnection()) {
                    execute(c, "UPDATE public.gem_admin_user SET system_admin=false WHERE admin_user_id=?", COMM_A_ID);
                }
            }
            require("Alpha Golfer|Alpha Event".equals(router.inGroup(COMM_A, GROUP_A, RoutingIsolationCheck::readFixture)),
                    "Commissioner optional MFA failed after restoring role.");
            System.out.println("Verified registry-atomic MFA enforcement, dual-role denial, and role changes without cached authorization.");
            deny(() -> router.inGroup(COMM_A, GROUP_B, RoutingIsolationCheck::mustNotRun));
            deny(() -> router.inGroup(COMM_B, GROUP_A, RoutingIsolationCheck::mustNotRun));
            deny(() -> router.inGroup(DISABLED, GROUP_A, RoutingIsolationCheck::mustNotRun));
            deny(() -> router.inGroup(new GroupDatabaseRouter.Identity(ISSUER, "unknown"), GROUP_A, RoutingIsolationCheck::mustNotRun));
            deny(() -> router.inGroup(new GroupDatabaseRouter.Identity("urn:wrong-issuer", "admin"), GROUP_A, RoutingIsolationCheck::mustNotRun));
            deny(() -> router.inGroup(ADMIN, UUID.randomUUID(), RoutingIsolationCheck::mustNotRun));
            deny(() -> router.inGroup(ADMIN, null, RoutingIsolationCheck::mustNotRun));
            deny(() -> router.inGroup(null, GROUP_A, RoutingIsolationCheck::mustNotRun));
            deny(() -> new GroupDatabaseRouter(systemPool, SYSTEM, Map.of())
                    .inGroup(ADMIN, GROUP_A, RoutingIsolationCheck::mustNotRun));
            deny(() -> new GroupDatabaseRouter(systemPool, SYSTEM, Map.of(
                    REF_A, new GroupDatabaseRouter.GroupPool(GROUP_B, B, bPool)))
                    .inGroup(ADMIN, GROUP_A, RoutingIsolationCheck::mustNotRun));
            // Simulate a mislabeled pool whose physical database and UUID are wrong.
            deny(() -> new GroupDatabaseRouter(systemPool, SYSTEM, Map.of(
                    REF_A, new GroupDatabaseRouter.GroupPool(GROUP_A, A, bPool)))
                    .inGroup(ADMIN, GROUP_A, RoutingIsolationCheck::mustNotRun));
            // Simulate a correct database name with the wrong provisioned UUID.
            try (var c = aPool.getConnection()) {
                execute(c, "UPDATE public.gem_group_identity SET group_id=?", GROUP_B);
            }
            try {
                deny(() -> router.inGroup(ADMIN, GROUP_A, RoutingIsolationCheck::mustNotRun));
            } finally {
                try (var c = aPool.getConnection()) {
                    execute(c, "UPDATE public.gem_group_identity SET group_id=?", GROUP_A);
                }
            }

            // Mutate one event with the same numeric ID, and ensure the other is unchanged.
            try {
                router.inGroup(COMM_A, GROUP_A, c -> {
                    require(execute(c, "UPDATE public.trip SET name='Alpha Modified' WHERE id=1") == 1, "Alpha update failed.");
                    return null;
                });
                require("Alpha Golfer|Alpha Modified".equals(router.inGroup(COMM_A, GROUP_A, RoutingIsolationCheck::readFixture)), "Alpha mutation not committed.");
                require("Bravo Golfer|Bravo Event".equals(router.inGroup(COMM_B, GROUP_B, RoutingIsolationCheck::readFixture)), "Alpha mutation leaked.");
            } finally {
                router.inGroup(ADMIN, GROUP_A, c -> { execute(c, "UPDATE public.trip SET name='Alpha Event' WHERE id=1"); return null; });
            }

            // Exception rolls back and clears the operation guard. Nested selection
            // cannot borrow a second connection, even for a System Administrator.
            try {
                router.inGroup(ADMIN, GROUP_A, c -> {
                    execute(c, "UPDATE public.trip SET name='Should Roll Back' WHERE id=1");
                    router.inGroup(ADMIN, GROUP_B, RoutingIsolationCheck::mustNotRun);
                    throw new AssertionError("Nested group operation should have failed.");
                });
                throw new AssertionError("Expected nested group denial.");
            } catch (IllegalStateException expected) {
                require("Nested group operations are not supported.".equals(expected.getMessage()), "Unexpected nested failure.");
            }
            require("Alpha Golfer|Alpha Event".equals(router.inGroup(COMM_A, GROUP_A, RoutingIsolationCheck::readFixture)), "Rollback failed.");
            require("Bravo Golfer|Bravo Event".equals(router.inGroup(COMM_B, GROUP_B, RoutingIsolationCheck::readFixture)), "Subsequent group operation failed.");

            // Exercise live registry rechecks, not cached permission decisions.
            try {
                try (var c = systemPool.getConnection()) {
                    execute(c, "UPDATE public.gem_group SET status='SUSPENDED' WHERE group_id=?", GROUP_A);
                }
                deny(() -> router.inGroup(COMM_A, GROUP_A, RoutingIsolationCheck::mustNotRun));
                deny(() -> router.inGroup(ADMIN, GROUP_A, RoutingIsolationCheck::mustNotRun));
            } finally {
                try (var c = systemPool.getConnection()) {
                    execute(c, "UPDATE public.gem_group SET status='ACTIVE' WHERE group_id=?", GROUP_A);
                }
            }
            try {
                try (var c = systemPool.getConnection()) {
                    execute(c, "UPDATE public.gem_admin_user SET active=false WHERE admin_user_id=?", COMM_A_ID);
                }
                deny(() -> router.inGroup(COMM_A, GROUP_A, RoutingIsolationCheck::mustNotRun));
            } finally {
                try (var c = systemPool.getConnection()) {
                    execute(c, "UPDATE public.gem_admin_user SET active=true WHERE admin_user_id=?", COMM_A_ID);
                }
            }
            try {
                try (var c = systemPool.getConnection()) {
                    execute(c, "DELETE FROM public.gem_group_commissioner WHERE group_id=? AND admin_user_id=?", GROUP_A, COMM_A_ID);
                }
                deny(() -> router.inGroup(COMM_A, GROUP_A, RoutingIsolationCheck::mustNotRun));
            } finally {
                try (var c = systemPool.getConnection()) {
                    execute(c, """
                            INSERT INTO public.gem_group_commissioner(group_id,admin_user_id,assigned_by_admin_user_id)
                            VALUES (?,?,?) ON CONFLICT DO NOTHING
                            """, GROUP_A, COMM_A_ID, ADMIN_ID);
                }
            }
            require("Alpha Golfer|Alpha Event".equals(router.inGroup(COMM_A, GROUP_A, RoutingIsolationCheck::readFixture)), "Final Alpha verification failed.");
            require("Bravo Golfer|Bravo Event".equals(router.inGroup(COMM_B, GROUP_B, RoutingIsolationCheck::readFixture)), "Final Bravo verification failed.");
            RoutingJpaCheck.verify(router, ADMIN, COMM_A, COMM_B, GROUP_A, GROUP_B);
            require(systemPool.getHikariPoolMXBean().getActiveConnections() == 0 &&
                    aPool.getHikariPoolMXBean().getActiveConnections() == 0 &&
                    bPool.getHikariPoolMXBean().getActiveConnections() == 0, "A pooled connection was not returned.");
            System.out.println("Verified all three pools returned every borrowed connection.");
        }

        System.out.println("MULTIGROUP-2A VERIFIED: overlapping player/event IDs, isolated reads and writes, transaction rollback,");
        System.out.println("explicit selection, issuer/subject, Commissioner restrictions, System Admin access,");
        System.out.println("suspended/disabled/revoked access, missing/mismatched mappings and database identity.");
        System.out.println("MULTIGROUP-2B VERIFIED: V011 identity and scoped Spring JPA/JDBC transactions.");
        System.out.println("MULTIGROUP-3C-1 VERIFIED: MFA-aware group authorization and explicit authenticated request scope.");
        System.out.println("Synthetic registry V002 and both group schemas V011 retained.");
        System.out.println("No ordinary application, DEV, PROD, existing E2E database or DEV registry was accessed.");
    }

    private static Connection connect(Target target) throws SQLException {
        return DriverManager.getConnection(target.url(), target.username(), target.password());
    }

    private static void verifyTarget(Target target, boolean system) throws SQLException {
        try (var c = connect(target); var s = c.createStatement();
             var r = s.executeQuery("""
                     SELECT current_database(), current_user,
                         to_regclass('public.flyway_schema_history') IS NOT NULL,
                         to_regclass('public.flyway_system_schema_history') IS NOT NULL,
                         to_regclass('public.trip') IS NOT NULL,
                         to_regclass('public.gem_group') IS NOT NULL
                     """)) {
            require(r.next() && target.database().equals(r.getString(1)) && target.username().equals(r.getString(2)),
                    "Unexpected test database or owner.");
            require(system ? !r.getBoolean(3) && !r.getBoolean(5) : !r.getBoolean(4) && !r.getBoolean(6),
                    "System/group schema mismatch.");
        }
    }

    private static void verifyNoConnect(Target from, Target to) throws SQLException {
        try (var unexpected = DriverManager.getConnection(to.url(), from.username(), from.password())) {
            throw new IllegalStateException("Unexpected cross-database permission: " + from.database() + " -> " + to.database());
        } catch (SQLException ex) {
            if (!"42501".equals(ex.getSQLState())) throw ex;
        }
    }

    private static void migrate(Target target, boolean system, UUID groupId, String label) throws SQLException {
        Flyway flyway = Flyway.configure().dataSource(target.url(), target.username(), target.password())
                .locations(system ? "classpath:db/system-migration" : "classpath:db/migration")
                .table(system ? "flyway_system_schema_history" : "flyway_schema_history")
                .defaultSchema("public").schemas("public")
                .baselineOnMigrate(false).validateOnMigrate(true).cleanDisabled(true).outOfOrder(false)
                .target(system ? "002" : "011").load();
        if (!system && flyway.info().current() != null &&
                MigrationVersion.fromVersion("010").equals(flyway.info().current().getVersion())) {
            prepareLegacyMarker(target, groupId, label);
        }
        flyway.migrate();
        flyway.validate();
        require(flyway.info().current() != null &&
                MigrationVersion.fromVersion(system ? "002" : "011").equals(flyway.info().current().getVersion()),
                "Unexpected routing test Flyway version.");
        System.out.println(target.database() + ": Flyway " + flyway.info().current().getVersion());
    }

    private static void seedRegistry(Target target) throws SQLException {
        try (var c = connect(target)) {
            c.setAutoCommit(false);
            try {
                execute(c, "LOCK TABLE public.gem_group, public.gem_admin_user, public.gem_group_commissioner IN SHARE ROW EXCLUSIVE MODE");
                if (count(c, "SELECT count(*) FROM public.gem_group") == 0 &&
                        count(c, "SELECT count(*) FROM public.gem_admin_user") == 0) {
                    String insert = """
                            INSERT INTO public.gem_group(group_id,slug,display_name,status,connection_ref,expected_database_name)
                            VALUES (?,?,?,'ACTIVE',?,?)
                            """;
                    execute(c, insert, GROUP_A, "routing-alpha", "Routing Alpha", REF_A, A);
                    execute(c, insert, GROUP_B, "routing-bravo", "Routing Bravo", REF_B, B);
                    String user = """
                            INSERT INTO public.gem_admin_user(admin_user_id,identity_issuer,identity_subject,display_name,active,system_admin)
                            VALUES (?, ?, ?, ?, ?, ?)
                            """;
                    execute(c, user, ADMIN_ID, ISSUER, "admin", "Fixture System Admin", true, true);
                    execute(c, user, COMM_A_ID, ISSUER, "commissioner-a", "Fixture Commissioner A", true, false);
                    execute(c, user, COMM_B_ID, ISSUER, "commissioner-b", "Fixture Commissioner B", true, false);
                    execute(c, user, DISABLED_ID, ISSUER, "disabled", "Fixture Disabled", false, false);
                    String assign = "INSERT INTO public.gem_group_commissioner(group_id,admin_user_id,assigned_by_admin_user_id) VALUES (?,?,?)";
                    execute(c, assign, GROUP_A, ADMIN_ID, ADMIN_ID);
                    execute(c, assign, GROUP_B, ADMIN_ID, ADMIN_ID);
                    execute(c, assign, GROUP_A, COMM_A_ID, ADMIN_ID);
                    execute(c, assign, GROUP_B, COMM_B_ID, ADMIN_ID);
                    execute(c, assign, GROUP_A, DISABLED_ID, ADMIN_ID);
                }
                require(count(c, "SELECT count(*) FROM public.gem_group") == 2
                        && count(c, "SELECT count(*) FROM public.gem_admin_user") == 4
                        && count(c, "SELECT count(*) FROM public.gem_admin_user WHERE identity_issuer=? AND admin_user_id=? AND identity_subject='admin' AND active AND system_admin", ISSUER, ADMIN_ID) == 1
                        && count(c, "SELECT count(*) FROM public.gem_admin_user WHERE identity_issuer=? AND admin_user_id=? AND identity_subject='commissioner-a' AND active AND NOT system_admin", ISSUER, COMM_A_ID) == 1
                        && count(c, "SELECT count(*) FROM public.gem_admin_user WHERE identity_issuer=? AND admin_user_id=? AND identity_subject='commissioner-b' AND active AND NOT system_admin", ISSUER, COMM_B_ID) == 1
                        && count(c, "SELECT count(*) FROM public.gem_admin_user WHERE identity_issuer=? AND admin_user_id=? AND identity_subject='disabled' AND NOT active AND NOT system_admin", ISSUER, DISABLED_ID) == 1
                        && count(c, "SELECT count(*) FROM public.gem_group_commissioner") == 5
                        && count(c, "SELECT count(*) FROM public.gem_group_commissioner WHERE (group_id=? AND admin_user_id IN (?,?,?)) OR (group_id=? AND admin_user_id IN (?,?))", GROUP_A, ADMIN_ID, COMM_A_ID, DISABLED_ID, GROUP_B, ADMIN_ID, COMM_B_ID) == 5
                        && count(c, "SELECT count(*) FROM public.gem_group WHERE group_id=? AND connection_ref=? AND expected_database_name=? AND status='ACTIVE'", GROUP_A, REF_A, A) == 1
                        && count(c, "SELECT count(*) FROM public.gem_group WHERE group_id=? AND connection_ref=? AND expected_database_name=? AND status='ACTIVE'", GROUP_B, REF_B, B) == 1,
                        "Test registry differs from expected fixture. No overwrite.");
                c.commit();
            } catch (SQLException | RuntimeException ex) { c.rollback(); throw ex; }
        }
    }

    // Only the known 2A test fixture used a pre-Flyway marker. Verify it and
    // the exact synthetic business rows before replacing ONLY that test table
    // with the normal V011 migration. No legacy table is dropped in real databases.
    private static void prepareLegacyMarker(Target target, UUID groupId, String label) throws SQLException {
        require((A.equals(target.database()) && GROUP_A.equals(groupId) && "Alpha".equals(label))
                        || (B.equals(target.database()) && GROUP_B.equals(groupId) && "Bravo".equals(label)),
                "Refusing unexpected legacy marker target.");
        try (var c = connect(target)) {
            c.setAutoCommit(false);
            try {
                if (count(c, "SELECT count(*) FROM pg_class WHERE oid=to_regclass('public.gem_group_identity') AND relkind='r'") == 1) {
                    GroupDatabaseIdentity.verify(c, target.database(), groupId);
                    requireFixture(c, label);
                    execute(c, "DROP TABLE public.gem_group_identity");
                    System.out.println(target.database() + ": replaced verified 2A fixture-only marker via V011.");
                }
                c.commit();
            } catch (SQLException | RuntimeException ex) { c.rollback(); throw ex; }
        }
    }

    private static void requireFixture(Connection c, String label) throws SQLException {
        require(count(c, "SELECT count(*) FROM public.player") == 1
                        && count(c, "SELECT count(*) FROM public.trip") == 1
                        && (label + " Golfer|" + label + " Event").equals(readFixture(c)),
                "Test group differs from expected fixture. No overwrite.");
    }

    private static void seedTenant(Target target, UUID groupId, String label) throws SQLException {
        try (var c = connect(target)) {
            c.setAutoCommit(false);
            try {
                if (count(c, "SELECT count(*) FROM public.player") == 0 &&
                        count(c, "SELECT count(*) FROM public.trip") == 0) {
                    execute(c, """
                            INSERT INTO public.player(id,first_name,last_name,display_name)
                            VALUES (1,?,'Golfer',?)
                            """, label, label + " Golfer");
                    execute(c, """
                            INSERT INTO public.trip(id,name,trip_year,trip_code)
                            VALUES (1,?,2026,?)
                            """, label + " Event", label.toUpperCase(java.util.Locale.ROOT));
                }
                requireFixture(c, label);
                GroupDatabaseIdentity.provision(c, target.database(), groupId);
                c.commit();
            } catch (SQLException | RuntimeException ex) { c.rollback(); throw ex; }
        }
    }

    private static void verifyProvisioning(Target target, UUID expected, UUID wrong) throws SQLException {
        try (var c = connect(target)) {
            c.setAutoCommit(false);
            try {
                GroupDatabaseIdentity.provision(c, target.database(), expected);
                deny(() -> GroupDatabaseIdentity.provision(c, target.database(), wrong));
                GroupDatabaseIdentity.verify(c, target.database(), expected);
                require(count(c, "SELECT count(*) FROM public.gem_group_identity") == 1,
                        "Expected one group marker.");
            } finally {
                c.rollback();
            }
        }
    }

    private static HikariDataSource pool(Target target) {
        var config = new HikariConfig();
        config.setJdbcUrl(target.url());
        config.setUsername(target.username());
        config.setPassword(target.password());
        config.setPoolName(target.database());
        config.setMaximumPoolSize(2);
        config.setMinimumIdle(0);
        config.setConnectionTimeout(5000);
        return new HikariDataSource(config);
    }

    private static String readFixture(Connection c) throws SQLException {
        try (var s = c.createStatement(); var r = s.executeQuery("""
                SELECT p.display_name, t.name FROM public.player p CROSS JOIN public.trip t
                WHERE p.id=1 AND t.id=1
                """)) {
            require(r.next(), "Fixture missing.");
            String result = r.getString(1) + "|" + r.getString(2);
            require(!r.next(), "Multiple fixture results.");
            return result;
        }
    }

    private static int count(Connection c, String sql, Object... args) throws SQLException {
        try (var s = c.prepareStatement(sql)) {
            bind(s, args);
            try (var r = s.executeQuery()) {
                require(r.next(), "Count missing.");
                return r.getInt(1);
            }
        }
    }

    private static int execute(Connection c, String sql, Object... args) throws SQLException {
        try (var s = c.prepareStatement(sql)) {
            bind(s, args);
            return s.executeUpdate();
        }
    }

    private static void bind(java.sql.PreparedStatement s, Object[] args) throws SQLException {
        for (int i=0; i<args.length; i++) s.setObject(i+1, args[i]);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private static Object mustNotRun(Connection ignored) {
        throw new AssertionError("Unauthorized tenant work executed.");
    }

    @FunctionalInterface private interface Checked { void run() throws SQLException; }

    private static void deny(Checked work) throws SQLException {
        try {
            work.run();
        } catch (GroupDatabaseRouter.AccessDenied expected) {
            return;
        }
        throw new AssertionError("Expected group access denial.");
    }
}
