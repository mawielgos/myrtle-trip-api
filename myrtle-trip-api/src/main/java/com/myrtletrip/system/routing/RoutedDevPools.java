package com.myrtletrip.system.routing;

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
 * Local read-only preview. Owns distinct pools, but exposes ONLY the scoped
 * group datasource as a Spring DataSource bean (via RoutedDevConfiguration).
 * No ordinary datasource fallback, mutation, migration, or default group.
 */
public final class RoutedDevPools implements AutoCloseable {
    public static final String REGISTRY_DB = "gem_system_dev";
    public static final String GROUP_DB = "myrtle_trip";
    public static final String REGISTRY_USER = "gem_dev_registry_reader";
    public static final String GROUP_USER = "gem_dev_myrtle_reader";
    public static final UUID GROUP_ID = UUID.fromString("ee3846bb-5b7f-4988-bc87-bb071b728424");
    static final String CONNECTION_REF = "myrtle-beach-dev";
    private final HikariDataSource registry;
    private final HikariDataSource group;
    private final ScopedGroupDataSource scoped;

    public RoutedDevPools(String registryPassword, String groupPassword) throws SQLException {
        HikariDataSource r = null, g = null;
        try {
            require(registryPassword != null && !registryPassword.isBlank()
                    && groupPassword != null && !groupPassword.isBlank(),
                    "Both dedicated DEV reader credentials are required.");
            r = pool(REGISTRY_DB, REGISTRY_USER, registryPassword);
            g = pool(GROUP_DB, GROUP_USER, groupPassword);
            try (var c = r.getConnection()) {
                verifyReader(c, REGISTRY_DB, REGISTRY_USER);
                verifyRegistryMapping(c);
            }
            try (var c = g.getConnection()) {
                verifyReader(c, GROUP_DB, GROUP_USER);
                GroupDatabaseIdentity.verify(c, GROUP_DB, GROUP_ID);
            }
            validate(r, true);
            validate(g, false);
            registry = r;
            group = g;
            scoped = new ScopedGroupDataSource(new GroupDatabaseRouter(registry, REGISTRY_DB,
                    Map.of(CONNECTION_REF, new GroupDatabaseRouter.GroupPool(GROUP_ID, GROUP_DB, group))));
        } catch (SQLException | RuntimeException | Error failure) {
            if (g != null) g.close();
            if (r != null) r.close();
            throw failure;
        }
    }

    public DataSource registry() { return registry; }
    public ScopedGroupDataSource scoped() { return scoped; }

    private static HikariDataSource pool(String db, String user, String password) {
        var config = new HikariConfig();
        config.setJdbcUrl("jdbc:postgresql://127.0.0.1:5432/" + db);
        config.setUsername(user);
        config.setPassword(password);
        config.setPoolName("gem-reader-" + db);
        config.setReadOnly(true);
        config.setMaximumPoolSize(3);
        config.setMinimumIdle(0);
        config.setConnectionTimeout(5000);
        config.setInitializationFailTimeout(5000);
        return new HikariDataSource(config);
    }

    // Verify actual physical identity, privileges and read-only scope before
    // the HTTP server or persistence unit is usable. No schema modifications.
    static void verifyReader(Connection c, String db, String user) throws SQLException {
        require(c.isReadOnly(), "DEV runtime pool must be read-only.");
        try (var statement = c.createStatement();
             var rows = statement.executeQuery("""
                     SELECT current_database(), current_user,
                            NOT (r.rolsuper OR r.rolcreatedb OR r.rolcreaterole OR
                                 r.rolreplication OR r.rolbypassrls),
                            NOT EXISTS (SELECT 1 FROM pg_auth_members m WHERE m.member=r.oid),
                            NOT has_schema_privilege(current_user, 'public', 'CREATE'),
                            NOT EXISTS (
                                SELECT 1 FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace
                                WHERE n.nspname='public' AND t.relkind IN ('r','p','v','m','f')
                                  AND has_table_privilege(current_user,t.oid,'INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER'))
                     FROM pg_roles r WHERE r.rolname=current_user
                     """)) {
            require(rows.next() && db.equals(rows.getString(1)) && user.equals(rows.getString(2))
                    && rows.getBoolean(3) && rows.getBoolean(4) && rows.getBoolean(5)
                    && rows.getBoolean(6) && !rows.next(),
                    "Unexpected database or privileged runtime reader.");
        }
    }

    static void verifyRegistryMapping(Connection c) throws SQLException {
        try (var statement = c.createStatement();
             var rows = statement.executeQuery("""
                     SELECT group_id, slug, status, connection_ref, expected_database_name
                     FROM public.gem_group
                     """)) {
            require(rows.next() && GROUP_ID.equals(rows.getObject(1, UUID.class))
                            && "myrtle-beach".equals(rows.getString(2))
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
        require(current != null && MigrationVersion.fromVersion(system ? "001" : "011").equals(current.getVersion()),
                "Unexpected Flyway schema version; runtime will not migrate.");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    @Override public void close() {
        group.close();
        registry.close();
    }
}
