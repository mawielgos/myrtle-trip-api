package com.myrtletrip.system.security;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;

/**
 * Secure DEV registry reader. Server-configured pool, a read-only JDBC
 * transaction for each resolution. No routing, no group database credentials,
 * no migrations, no writes, and no default datasource.
 */
final class DevRegistryLookup implements RegistryAuthorization.Lookup {
    private final javax.sql.DataSource registry;

    DevRegistryLookup(javax.sql.DataSource registry) {
        this.registry = java.util.Objects.requireNonNull(registry);
    }

    @Override
    public Optional<RegistryAuthorization.Account> find(String issuer, String subject) throws SQLException {
        try (var connection = registry.getConnection()) {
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
