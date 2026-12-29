package com.myrtletrip.system.routing;

import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.Objects;
import java.util.UUID;

/**
 * Explicit, authorized scope for existing Spring JDBC/JPA transaction management.
 * Not registered as an application bean yet. No implicit/boot/default group.
 * Open the scope BEFORE the Spring transaction or persistence context, and close
 * the latter before returning. Only trusted synchronous server work belongs here.
 */
public final class ScopedGroupDataSource extends AbstractDataSource {
    private final GroupDatabaseRouter router;
    private static final ThreadLocal<String> AUTHORIZED_SLUG = new ThreadLocal<>();

    /** Only set after the registry-authorized scope has opened. Never from HTTP input. */
    public static String authorizedGroupSlug() { return AUTHORIZED_SLUG.get(); }
    private final ThreadLocal<GroupDatabaseRouter.GroupPool> current = new ThreadLocal<>();

    public ScopedGroupDataSource(GroupDatabaseRouter router) {
        this.router = Objects.requireNonNull(router);
    }

    @FunctionalInterface
    public interface ScopedWork<T> {
        T execute() throws SQLException;
    }

    public <T> T inGroup(GroupDatabaseRouter.Identity identity, UUID groupId, ScopedWork<T> work)
            throws SQLException {
        Objects.requireNonNull(work);
        if (current.get() != null || AUTHORIZED_SLUG.get() != null) {
            throw new IllegalStateException("Nested group scopes are not supported.");
        }
        requireNoSpringContext();
        return router.withAuthorizedPool(identity, groupId, pool -> {
            current.set(pool);
            AUTHORIZED_SLUG.set(pool.slug());
            try {
                T result = work.execute();
                requireNoSpringContext();
                return result;
            } finally {
                AUTHORIZED_SLUG.remove();
                current.remove();
            }
        });
    }

    private static void requireNoSpringContext() {
        // A previously bound EntityManager/connection can bypass getConnection(),
        // so do not start or switch a group with ANY ambient Spring resource.
        if (TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive()
                || !TransactionSynchronizationManager.getResourceMap().isEmpty()) {
            throw new IllegalStateException("Group scope requires no ambient Spring transaction or resources.");
        }
    }

    @Override
    public Connection getConnection() throws SQLException {
        GroupDatabaseRouter.GroupPool pool = current.get();
        if (pool == null) {
            throw new SQLNonTransientConnectionException("Explicit authorized group scope required.", "28000");
        }
        // Spring, not the router, manages the connection's transaction here.
        Connection connection = pool.dataSource().getConnection();
        try {
            GroupDatabaseIdentity.verify(connection, pool.databaseName(), pool.groupId());
            return connection;
        } catch (SQLException | RuntimeException | Error ex) {
            try {
                connection.close();
            } catch (SQLException closeFailure) {
                ex.addSuppressed(closeFailure);
            }
            throw ex;
        }
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        throw new SQLFeatureNotSupportedException("Group credentials are configured server-side.");
    }
}
