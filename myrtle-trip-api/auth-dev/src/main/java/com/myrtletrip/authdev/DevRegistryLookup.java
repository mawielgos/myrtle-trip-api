package com.myrtletrip.authdev;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;

/**
 * Local DEV harness only. Fixed database and user, a new read-only JDBC
 * transaction for each resolution. No routing, no group database credentials,
 * no migrations, no writes, and no default datasource.
 */
final class DevRegistryLookup implements RegistryAuthorization.Lookup {
    private static final String URL = "jdbc:postgresql://127.0.0.1:5432/gem_system_dev";
    private final Connector connector;

    @FunctionalInterface
    interface Connector { Connection open() throws SQLException; }

    DevRegistryLookup(Connector connector) { this.connector = connector; }

    static DevRegistryLookup local(String password) {
        if (password == null || password.isBlank()) {
            // Auth-only mode can still verify the signed claims.
            return new DevRegistryLookup(() -> { throw new SQLException("Registry not enabled."); });
        }
        return new DevRegistryLookup(() -> {
            var props = new Properties();
            props.setProperty("user", "myrtle_app");
            props.setProperty("password", password);
            props.setProperty("connectTimeout", "5");
            props.setProperty("socketTimeout", "5");
            props.setProperty("ApplicationName", "GEM-auth-dev-registry-read");
            return DriverManager.getConnection(URL, props);
        });
    }

    @Override
    public Optional<RegistryAuthorization.Account> find(String issuer, String subject) throws SQLException {
        try (var connection = connector.open()) {
            connection.setReadOnly(true);
            connection.setAutoCommit(false);
            try {
                // One SQL snapshot of identity, active flag, role and ACTIVE groups.
                // LEFT JOIN preserves an active System Administrator with zero active
                // groups; inactive/unregistered accounts return no rows.
                try (var statement = connection.prepareStatement("""
                        SELECT a.system_admin, g.group_id, g.slug, g.display_name,
                               c.admin_user_id IS NOT NULL AS commissioner
                        FROM public.gem_admin_user a
                        LEFT JOIN public.gem_group g ON g.status='ACTIVE'
                          AND (a.system_admin OR EXISTS (
                            SELECT 1 FROM public.gem_group_commissioner assignment
                            WHERE assignment.group_id=g.group_id
                              AND assignment.admin_user_id=a.admin_user_id))
                        LEFT JOIN public.gem_group_commissioner c
                          ON c.group_id=g.group_id AND c.admin_user_id=a.admin_user_id
                        WHERE a.identity_issuer=? AND a.identity_subject=? AND a.active
                          AND current_database()='gem_system_dev'
                        ORDER BY g.display_name, g.group_id
                        """)) {
                    statement.setString(1, issuer);
                    statement.setString(2, subject);
                    statement.setQueryTimeout(5);
                    try (var rows = statement.executeQuery()) {
                        if (!rows.next()) return Optional.empty();
                        boolean systemAdmin = rows.getBoolean(1);
                        var groups = new ArrayList<RegistryAuthorization.GroupOption>();
                        do {
                            UUID group = rows.getObject(2, UUID.class);
                            if (group != null) {
                                groups.add(new RegistryAuthorization.GroupOption(
                                        group, rows.getString(3), rows.getString(4), rows.getBoolean(5)));
                            }
                        } while (rows.next());
                        return Optional.of(new RegistryAuthorization.Account(systemAdmin, groups));
                    }
                }
            } finally {
                connection.rollback();
            }
        }
    }
}
