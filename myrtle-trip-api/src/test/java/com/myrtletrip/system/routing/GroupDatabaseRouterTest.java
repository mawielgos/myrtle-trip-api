package com.myrtletrip.system.routing;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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
        verify(tenantConnection).setAutoCommit(false);
        verify(tenantConnection).commit();
        verify(tenantConnection).close();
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
}
