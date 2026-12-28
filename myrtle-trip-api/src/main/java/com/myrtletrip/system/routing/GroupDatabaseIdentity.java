package com.myrtletrip.system.routing;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.UUID;

/** The provisioned database, not a JDBC URL alone, establishes group identity. */
final class GroupDatabaseIdentity {
    private GroupDatabaseIdentity() {}

    static void verify(Connection connection, String databaseName, UUID groupId) throws SQLException {
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("""
                     SELECT current_database(), group_id FROM public.gem_group_identity
                     """)) {
            if (!rows.next() || !databaseName.equals(rows.getString(1))
                    || !groupId.equals(rows.getObject(2, UUID.class)) || rows.next()) {
                throw new GroupDatabaseRouter.AccessDenied();
            }
        }
    }

    /**
     * Provisioning-owner operation only, inside an explicit caller-managed transaction.
     * Idempotent for the same identity; never replaces or deletes a marker.
     * The caller has already resolved the UUID and expected database from trusted provisioning config.
     */
    static void provision(Connection connection, String databaseName, UUID groupId) throws SQLException {
        Objects.requireNonNull(databaseName);
        Objects.requireNonNull(groupId);
        if (connection.getAutoCommit()) {
            throw new IllegalStateException("Group identity provisioning requires an explicit transaction.");
        }
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT current_database()")) {
            if (!rows.next() || !databaseName.equals(rows.getString(1)) || rows.next()) {
                throw new GroupDatabaseRouter.AccessDenied();
            }
        }
        try (var lock = connection.createStatement()) {
            lock.execute("LOCK TABLE public.gem_group_identity IN SHARE ROW EXCLUSIVE MODE");
        }
        try (var statement = connection.prepareStatement("""
                INSERT INTO public.gem_group_identity (group_id)
                SELECT ? WHERE NOT EXISTS (SELECT 1 FROM public.gem_group_identity)
                """)) {
            statement.setObject(1, groupId);
            statement.executeUpdate();
        }
        verify(connection, databaseName, groupId);
    }
}
