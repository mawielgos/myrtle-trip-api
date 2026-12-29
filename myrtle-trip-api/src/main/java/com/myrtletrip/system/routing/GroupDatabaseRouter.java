package com.myrtletrip.system.routing;

import com.myrtletrip.system.security.DevMfaPolicy;
import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Shared routing authorization foundation. Not a Spring bean, HTTP endpoint or authentication mechanism.
 * Only trusted server-side code may construct an identity, after external authentication.
 * A client-supplied group ID is a selection, never permission.
 */
public final class GroupDatabaseRouter {
    /**
     * Request-scoped, server-verified identity. The MFA flag must come only
     * from fresh signed Cognito authentication evidence, never a client
     * request, an enrolment/preference flag, or a cached registry role.
     * Synthetic fixture code may construct identities for local tests only.
     */
    public record Identity(String issuer, String subject, boolean systemAdminMfaVerified) {
        // The older identity-only form is deliberately insufficient for a
        // System Administrator, including a dual-role Commissioner.
        public Identity(String issuer, String subject) {
            this(issuer, subject, false);
        }

        public Identity {
            if (issuer == null || issuer.isBlank() || subject == null || subject.isBlank()) {
                throw new IllegalArgumentException("A verified issuer and subject are required.");
            }
        }
    }

    public record GroupPool(UUID groupId, String databaseName, DataSource dataSource, String slug) {
        public GroupPool(UUID groupId, String databaseName, DataSource dataSource) {
            this(groupId, databaseName, dataSource, null);
        }
        public GroupPool {
            Objects.requireNonNull(groupId);
            Objects.requireNonNull(databaseName);
            Objects.requireNonNull(dataSource);
        }
    }

    @FunctionalInterface
    public interface Work<T> {
        // Trusted JDBC code only. Do not return connections, statements, result sets,
        // lazy results or start asynchronous work using this connection.
        T execute(Connection connection) throws SQLException;
    }

    public static final class AccessDenied extends RuntimeException {
        public AccessDenied() { super("Group access denied."); }
    }

    private final DataSource registry;
    private final String registryDatabase;
    private final Map<String, GroupPool> pools;
    private final DevMfaPolicy mfaPolicy;
    private final ThreadLocal<Boolean> executing = new ThreadLocal<>();

    public GroupDatabaseRouter(DataSource registry, String registryDatabase, Map<String, GroupPool> pools) {
        this(registry, registryDatabase, pools, DevMfaPolicy.required());
    }

    // Relaxation is possible only through the guarded local pool factory.
    GroupDatabaseRouter(DataSource registry, String registryDatabase, Map<String, GroupPool> pools,
                        DevMfaPolicy mfaPolicy) {
        this.registry = Objects.requireNonNull(registry);
        this.registryDatabase = Objects.requireNonNull(registryDatabase);
        this.pools = Map.copyOf(pools);
        this.mfaPolicy = Objects.requireNonNull(mfaPolicy);
        if (!mfaPolicy.isRequired() && (!RoutedDevPools.REGISTRY_DB.equals(registryDatabase)
                || !pools.containsKey(RoutedDevPools.CONNECTION_REF)
                || !RoutedDevPools.GROUP_DB.equals(pools.get(RoutedDevPools.CONNECTION_REF).databaseName())
                || !RoutedDevPools.GROUP_ID.equals(pools.get(RoutedDevPools.CONNECTION_REF).groupId())
                || pools.entrySet().stream().anyMatch(e -> !RoutedDevPools.CONNECTION_REF.equals(e.getKey())
                        && !DevGroupSlot.allowed(e.getKey(),e.getValue().groupId(),e.getValue().databaseName())))) {
            throw new IllegalArgumentException("Relaxed MFA policy is restricted to the configured local DEV group.");
        }
    }

    /**
     * One authorized group, one connection, one transaction. No implicit group,
     * no default pool, no automatic fallback. Recheck access on every operation.
     * Registry and tenant transactions are deliberately separate.
     */
    public <T> T inGroup(Identity identity, UUID groupId, Work<T> work) throws SQLException {
        Objects.requireNonNull(work);
        return withAuthorizedPool(identity, groupId, pool -> {
            try (Connection connection = pool.dataSource().getConnection()) {
                connection.setAutoCommit(false);
                try {
                    GroupDatabaseIdentity.verify(connection, pool.databaseName(), pool.groupId());
                    T result = work.execute(connection);
                    connection.commit();
                    return result;
                } catch (SQLException | RuntimeException | Error ex) {
                    try {
                        connection.rollback();
                    } catch (SQLException rollbackFailure) {
                        ex.addSuppressed(rollbackFailure);
                    }
                    throw ex;
                }
            }
        });
    }

    // Package-internal seam for the Spring-scoped datasource. Both the original
    // JDBC operation and the Spring transaction scope share the same nesting guard.
    @FunctionalInterface
    interface PoolWork<T> {
        T execute(GroupPool pool) throws SQLException;
    }

    <T> T withAuthorizedPool(Identity identity, UUID groupId, PoolWork<T> work) throws SQLException {
        if (identity == null || groupId == null) throw new AccessDenied();
        Objects.requireNonNull(work);
        if (Boolean.TRUE.equals(executing.get())) {
            throw new IllegalStateException("Nested group operations are not supported.");
        }
        executing.set(true);
        try {
            return work.execute(authorizedPool(identity, groupId));
        } finally {
            executing.remove();
        }
    }

    private GroupPool authorizedPool(Identity identity, UUID groupId) throws SQLException {
        // One registry snapshot decides active identity, group status, MFA,
        // assignment and mapping. A dual-role admin may not bypass MFA via an
        // assignment. Checking this in SQL also handles role changes since login.
        // Same denial for unknown group, inactive user or missing permission.
        try (var connection = registry.getConnection();
             var statement = connection.prepareStatement("""
                     SELECT g.connection_ref, g.expected_database_name, g.slug
                     FROM public.gem_group g
                     JOIN public.gem_admin_user a
                       ON a.identity_issuer=? AND a.identity_subject=? AND a.active
                     WHERE g.group_id=? AND g.status='ACTIVE' AND current_database()=?
                       AND (NOT a.system_admin OR ?)
                       AND (a.system_admin OR EXISTS (
                           SELECT 1 FROM public.gem_group_commissioner c
                           WHERE c.group_id=g.group_id AND c.admin_user_id=a.admin_user_id))
                     """)) {
            statement.setString(1, identity.issuer());
            statement.setString(2, identity.subject());
            statement.setObject(3, groupId);
            statement.setString(4, registryDatabase);
            statement.setBoolean(5, mfaPolicy.permits(identity.systemAdminMfaVerified()));
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) throw new AccessDenied();
                String ref = rows.getString(1);
                String expectedDb = rows.getString(2);
                GroupPool pool = ref == null ? null : pools.get(ref);
                String slug = rows.getString(3);
                if (pool == null || !groupId.equals(pool.groupId())
                        || !pool.databaseName().equals(expectedDb) || rows.next()) {
                    throw new AccessDenied();
                }
                return new GroupPool(pool.groupId(), pool.databaseName(), pool.dataSource(), slug);
            }
        }
    }

}
