package com.myrtletrip.system.routing;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.concurrent.CompletableFuture;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GroupDatabaseRouterTest {
    private static final UUID GROUP = UUID.randomUUID();
    private static final String DB = "tenant_a";
    private static final String SYSTEM = "gem_system_e2e_test";
    private static final GroupDatabaseRouter.Identity USER =
            new GroupDatabaseRouter.Identity("issuer", "subject");

    private final DataSource registry = mock(DataSource.class);
    private final DataSource tenant = mock(DataSource.class);
    private final Connection registryConnection = mock(Connection.class);
    private final Connection tenantConnection = mock(Connection.class);
    private final PreparedStatement permission = mock(PreparedStatement.class);
    private final ResultSet route = mock(ResultSet.class);
    private final Statement markerStatement = mock(Statement.class);
    private final ResultSet marker = mock(ResultSet.class);
    private GroupDatabaseRouter router;

    @BeforeEach
    void configure() throws SQLException {
        when(registry.getConnection()).thenReturn(registryConnection);
        when(registryConnection.prepareStatement(anyString())).thenReturn(permission);
        when(permission.executeQuery()).thenReturn(route);
        when(route.next()).thenReturn(true, false);
        when(route.getString(1)).thenReturn("ref-a");
        when(route.getString(2)).thenReturn(DB);
        when(tenant.getConnection()).thenReturn(tenantConnection);
        when(tenantConnection.createStatement()).thenReturn(markerStatement);
        when(markerStatement.executeQuery(anyString())).thenReturn(marker);
        when(marker.next()).thenReturn(true, false);
        when(marker.getString(1)).thenReturn(DB);
        when(marker.getObject(2, UUID.class)).thenReturn(GROUP);
        router = new GroupDatabaseRouter(registry, SYSTEM,
                Map.of("ref-a", new GroupDatabaseRouter.GroupPool(GROUP, DB, tenant)));
    }

    @Test
    void verifiesPermissionAndIdentityBeforeWorkAndCommits() throws SQLException {
        assertEquals("result", router.inGroup(USER, GROUP, c -> {
            assertSame(tenantConnection, c);
            verify(marker).getObject(2, UUID.class);
            verify(registryConnection).close();
            return "result";
        }));
        verify(permission).setString(1, "issuer");
        verify(permission).setString(2, "subject");
        verify(permission).setObject(3, GROUP);
        verify(permission).setString(4, SYSTEM);
        verify(permission).setBoolean(5, false);
        verify(tenantConnection).setAutoCommit(false);
        verify(tenantConnection).commit();
        verify(tenantConnection).close();
    }

    @Test
    void routingRequiresMfaForSystemAdminInSameRegistryQuery() throws SQLException {
        var id = new GroupDatabaseRouter.Identity("issuer", "subject", true);
        router.inGroup(id, GROUP, c -> "ok");
        var sql = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(registryConnection).prepareStatement(sql.capture());
        assertTrue(sql.getValue().contains("AND (NOT a.system_admin OR ?)"));
        assertTrue(sql.getValue().contains("AND (a.system_admin OR EXISTS"));
        verify(permission).setBoolean(5, true);
    }

    @Test
    void missingMfaBindsFalseAndRegistryDenialStopsTenantBorrow() throws SQLException {
        assertFalse(USER.systemAdminMfaVerified());
        when(route.next()).thenReturn(false);
        assertThrows(GroupDatabaseRouter.AccessDenied.class, () -> router.inGroup(USER, GROUP, c -> fail()));
        verify(permission).setBoolean(5, false);
        verifyNoInteractions(tenant);
    }

    @Test
    void relaxedPolicyOnlyWorksForFixedLocalDevMappingAndNeverOverridesRegistryDenial() throws SQLException {
        var policy = com.myrtletrip.system.security.DevMfaPolicyTest.relaxed();
        assertThrows(IllegalArgumentException.class, () -> new GroupDatabaseRouter(registry,SYSTEM,
                Map.of("ref-a",new GroupDatabaseRouter.GroupPool(GROUP,DB,tenant)),policy));
        var local = new GroupDatabaseRouter(registry,RoutedDevPools.REGISTRY_DB,
                Map.of(RoutedDevPools.CONNECTION_REF,new GroupDatabaseRouter.GroupPool(
                        RoutedDevPools.GROUP_ID,RoutedDevPools.GROUP_DB,tenant)),policy);
        when(route.next()).thenReturn(false);
        assertThrows(GroupDatabaseRouter.AccessDenied.class, () -> local.inGroup(USER,RoutedDevPools.GROUP_ID,c -> fail()));
        verify(permission).setBoolean(5,true);
        assertFalse(USER.systemAdminMfaVerified());
        verifyNoInteractions(tenant);
    }

    @Test
    void relaxedLocalRoutingStillChecksPhysicalGroupIdentity() throws SQLException {
        var policy = com.myrtletrip.system.security.DevMfaPolicyTest.relaxed();
        var local = new GroupDatabaseRouter(registry,RoutedDevPools.REGISTRY_DB,
                Map.of(RoutedDevPools.CONNECTION_REF,new GroupDatabaseRouter.GroupPool(
                        RoutedDevPools.GROUP_ID,RoutedDevPools.GROUP_DB,tenant)),policy);
        when(route.getString(1)).thenReturn(RoutedDevPools.CONNECTION_REF);
        when(route.getString(2)).thenReturn(RoutedDevPools.GROUP_DB);
        when(marker.getString(1)).thenReturn(RoutedDevPools.GROUP_DB);
        when(marker.getObject(2,UUID.class)).thenReturn(RoutedDevPools.GROUP_ID);
        assertEquals("ok", local.inGroup(USER,RoutedDevPools.GROUP_ID,c -> "ok"));
        assertFalse(USER.systemAdminMfaVerified());
        verify(permission).setBoolean(5,true);
        verify(marker).getObject(2,UUID.class);
    }

    @Test
    void relaxedLocalScopeUsesVerifiedSecondGroupSlugAndClearsIt() throws SQLException {
        var slot = new DevGroupSlot(1);
        var policy = com.myrtletrip.system.security.DevMfaPolicyTest.relaxed();
        var myrtle = mock(DataSource.class);
        var local = new GroupDatabaseRouter(registry,RoutedDevPools.REGISTRY_DB, Map.of(
                RoutedDevPools.CONNECTION_REF,new GroupDatabaseRouter.GroupPool(
                        RoutedDevPools.GROUP_ID,RoutedDevPools.GROUP_DB,myrtle),
                slot.ref(),new GroupDatabaseRouter.GroupPool(slot.id(),slot.database(),tenant)),policy);
        when(route.getString(1)).thenReturn(slot.ref());
        when(route.getString(2)).thenReturn(slot.database());
        when(route.getString(3)).thenReturn("second-group");
        var scoped = new ScopedGroupDataSource(local);
        var env = new org.springframework.mock.env.MockEnvironment().withProperty("GEM_DEV_UI_MODE","vite");
        env.setActiveProfiles("gem-secure-dev");
        assertNull(ScopedGroupDataSource.authorizedGroupSlug());
        scoped.inGroup(USER,slot.id(),() -> {
            assertEquals("second-group",ScopedGroupDataSource.authorizedGroupSlug());
            assertEquals("http://localhost:5173/participant?group=second-group",
                    com.myrtletrip.system.security.LocalDevUi.secureParticipantCaptureUrl(env));
            return null;
        });
        assertNull(ScopedGroupDataSource.authorizedGroupSlug());
        verifyNoInteractions(myrtle,tenant);
    }

    @Test
    void verifiedMfaDoesNotOverrideRegistryDenial() throws SQLException {
        when(route.next()).thenReturn(false);
        var id = new GroupDatabaseRouter.Identity("issuer", "subject", true);
        assertThrows(GroupDatabaseRouter.AccessDenied.class, () -> router.inGroup(id, GROUP, c -> fail()));
        verify(permission).setBoolean(5, true);
        verifyNoInteractions(tenant);
    }

    @Test
    void requiresExplicitGroupAndIdentity() {
        assertThrows(GroupDatabaseRouter.AccessDenied.class, () -> router.inGroup(null, GROUP, c -> fail()));
        assertThrows(GroupDatabaseRouter.AccessDenied.class, () -> router.inGroup(USER, null, c -> fail()));
        verifyNoInteractions(registry, tenant);
    }

    @Test
    void registryDenialNeverOpensTenant() throws SQLException {
        when(route.next()).thenReturn(false);
        assertThrows(GroupDatabaseRouter.AccessDenied.class, () -> router.inGroup(USER, GROUP, c -> fail()));
        verifyNoInteractions(tenant);
        verify(registryConnection).close();
    }

    @Test
    void noDefaultPoolWhenRegistryReferenceUnknown() throws SQLException {
        when(route.getString(1)).thenReturn("unknown");
        assertThrows(GroupDatabaseRouter.AccessDenied.class, () -> router.inGroup(USER, GROUP, c -> fail()));
        verifyNoInteractions(tenant);
    }

    @Test
    void wrongConfiguredGroupCannotOpenPool() {
        assertThrows(GroupDatabaseRouter.AccessDenied.class, () -> router.inGroup(USER, UUID.randomUUID(), c -> fail()));
        verifyNoInteractions(tenant);
    }

    @Test
    void wrongConfiguredDatabaseCannotOpenPool() throws SQLException {
        when(route.getString(2)).thenReturn("other_database");
        assertThrows(GroupDatabaseRouter.AccessDenied.class, () -> router.inGroup(USER, GROUP, c -> fail()));
        verifyNoInteractions(tenant);
    }

    @Test
    void wrongPhysicalDatabaseRejectedBeforeWork() throws SQLException {
        when(marker.getString(1)).thenReturn("other_database");
        assertThrows(GroupDatabaseRouter.AccessDenied.class, () -> router.inGroup(USER, GROUP, c -> fail()));
        verify(tenantConnection).rollback();
        verify(tenantConnection, never()).commit();
        verify(tenantConnection).close();
    }

    @Test
    void wrongPhysicalGroupUuidRejectedBeforeWork() throws SQLException {
        when(marker.getObject(2, UUID.class)).thenReturn(UUID.randomUUID());
        assertThrows(GroupDatabaseRouter.AccessDenied.class, () -> router.inGroup(USER, GROUP, c -> fail()));
        verify(tenantConnection).rollback();
        verify(tenantConnection, never()).commit();
    }

    @Test
    void missingOrDuplicateMarkerRejected() throws SQLException {
        when(marker.next()).thenReturn(false);
        assertThrows(GroupDatabaseRouter.AccessDenied.class, () -> router.inGroup(USER, GROUP, c -> fail()));
        when(route.next()).thenReturn(true, false);
        when(marker.next()).thenReturn(true, true);
        assertThrows(GroupDatabaseRouter.AccessDenied.class, () -> router.inGroup(USER, GROUP, c -> fail()));
        verify(tenantConnection, times(2)).rollback();
    }

    @Test
    void registryUnavailableDoesNotFallback() throws SQLException {
        when(registry.getConnection()).thenThrow(new SQLException("registry unavailable"));
        assertThrows(SQLException.class, () -> router.inGroup(USER, GROUP, c -> fail()));
        verifyNoInteractions(tenant);
    }

    @Test
    void tenantUnavailableDoesNotFallback() throws SQLException {
        when(tenant.getConnection()).thenThrow(new SQLException("tenant unavailable"));
        assertThrows(SQLException.class, () -> router.inGroup(USER, GROUP, c -> fail()));
        verify(tenant, times(1)).getConnection();
    }

    @Test
    void sqlFailureRollsBackAndNextOperationWorks() throws SQLException {
        assertThrows(SQLException.class, () -> router.inGroup(USER, GROUP, c -> {
            throw new SQLException("write failed");
        }));
        verify(tenantConnection).rollback();
        verify(tenantConnection, never()).commit();
        verify(tenantConnection).close();
        when(route.next()).thenReturn(true, false);
        when(marker.next()).thenReturn(true, false);
        assertEquals("ok", router.inGroup(USER, GROUP, c -> "ok"));
        verify(tenantConnection).commit();
    }

    @Test
    void nestedSelectionRejectedBeforeSecondRegistryLookup() throws SQLException {
        assertThrows(IllegalStateException.class, () -> router.inGroup(USER, GROUP, c ->
                router.inGroup(USER, UUID.randomUUID(), other -> fail())));
        verify(registry, times(1)).getConnection();
        verify(tenantConnection).rollback();
        verify(tenantConnection).close();
    }

    @Test
    void scopedDatasourceRequiresAuthorizedScopeAndRejectsCallerCredentials() throws SQLException {
        var scoped = new ScopedGroupDataSource(router);
        assertEquals("28000", assertThrows(SQLException.class, scoped::getConnection).getSQLState());
        assertThrows(SQLException.class, () -> scoped.getConnection("user", "password"));
        verifyNoInteractions(registry, tenant);
    }

    @Test
    void scopedDatasourceVerifiesEachConnectionButLeavesTransactionToSpring() throws SQLException {
        var scoped = new ScopedGroupDataSource(router);
        scoped.inGroup(USER, GROUP, () -> {
            try (Connection c = scoped.getConnection()) {
                assertSame(tenantConnection, c);
                verify(marker).getObject(2, UUID.class);
            }
            when(marker.next()).thenReturn(true, false);
            try (Connection c = scoped.getConnection()) {
                assertSame(tenantConnection, c);
            }
            return null;
        });
        verify(tenant, times(2)).getConnection();
        verify(marker, times(2)).getObject(2, UUID.class);
        verify(tenantConnection, never()).setAutoCommit(anyBoolean());
        verify(tenantConnection, never()).commit();
        verify(tenantConnection, never()).rollback();
        verify(tenantConnection, times(2)).close();
        assertThrows(SQLException.class, scoped::getConnection);
    }

    @Test
    void scopedDatasourceDeniesUnauthorizedBeforeCallback() throws SQLException {
        var scoped = new ScopedGroupDataSource(router);
        when(route.next()).thenReturn(false);
        assertThrows(GroupDatabaseRouter.AccessDenied.class, () -> scoped.inGroup(USER, GROUP, () -> fail()));
        verifyNoInteractions(tenant);
    }

    @Test
    void scopedDatasourceClosesConnectionIfIdentityMismatch() throws SQLException {
        var scoped = new ScopedGroupDataSource(router);
        when(marker.getObject(2, UUID.class)).thenReturn(UUID.randomUUID());
        assertThrows(GroupDatabaseRouter.AccessDenied.class,
                () -> scoped.inGroup(USER, GROUP, scoped::getConnection));
        verify(tenantConnection).close();
        assertThrows(SQLException.class, scoped::getConnection);
    }

    @Test
    void scopedDatasourceClosesConnectionIfMarkerQueryFails() throws SQLException {
        var scoped = new ScopedGroupDataSource(router);
        when(markerStatement.executeQuery(anyString())).thenThrow(new SQLException("missing marker"));
        assertThrows(SQLException.class, () -> scoped.inGroup(USER, GROUP, scoped::getConnection));
        verify(tenantConnection).close();
        assertThrows(SQLException.class, scoped::getConnection);
    }

    @Test
    void scopedDatasourceRejectsAmbientSpringTransaction() {
        var scoped = new ScopedGroupDataSource(router);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThrows(IllegalStateException.class, () -> scoped.inGroup(USER, GROUP, () -> fail()));
            verifyNoInteractions(registry, tenant);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void scopedDatasourceRejectsAlreadyBoundPersistenceResource() {
        var scoped = new ScopedGroupDataSource(router);
        var key = new Object();
        TransactionSynchronizationManager.bindResource(key, new Object());
        try {
            assertThrows(IllegalStateException.class, () -> scoped.inGroup(USER, GROUP, () -> fail()));
            verifyNoInteractions(registry, tenant);
        } finally {
            TransactionSynchronizationManager.unbindResource(key);
        }
    }

    @Test
    void scopedDatasourceRejectsNestedGroupScopeAndDirectRouterOperation() throws SQLException {
        var scoped = new ScopedGroupDataSource(router);
        scoped.inGroup(USER, GROUP, () -> {
            assertThrows(IllegalStateException.class, () -> scoped.inGroup(USER, GROUP, () -> fail()));
            assertThrows(IllegalStateException.class, () -> router.inGroup(USER, GROUP, c -> fail()));
            return null;
        });
        verify(registry, times(1)).getConnection();
        verifyNoInteractions(tenant);
    }

    @Test
    void directRouterRejectsNestedSpringScope() throws SQLException {
        var scoped = new ScopedGroupDataSource(router);
        router.inGroup(USER, GROUP, c -> {
            assertThrows(IllegalStateException.class, () -> scoped.inGroup(USER, GROUP, () -> fail()));
            return null;
        });
        verify(registry, times(1)).getConnection();
        verify(tenant, times(1)).getConnection();
    }

    @Test
    void scopedDatasourceClearsFailedScopeAndAllowsLaterAuthorization() throws SQLException {
        var scoped = new ScopedGroupDataSource(router);
        assertThrows(IllegalStateException.class, () -> scoped.inGroup(USER, GROUP, () -> {
            throw new IllegalStateException("work failed");
        }));
        assertThrows(SQLException.class, scoped::getConnection);
        when(route.next()).thenReturn(true, false);
        assertEquals("ok", scoped.inGroup(USER, GROUP, () -> "ok"));
        verify(registry, times(2)).getConnection();
    }

    @Test
    void scopedDatasourceDoesNotInheritGroupOnAsyncThread() throws SQLException {
        var scoped = new ScopedGroupDataSource(router);
        scoped.inGroup(USER, GROUP, () -> {
            CompletableFuture.runAsync(() ->
                    assertThrows(SQLException.class, scoped::getConnection)).join();
            return null;
        });
        verifyNoInteractions(tenant);
    }
}
