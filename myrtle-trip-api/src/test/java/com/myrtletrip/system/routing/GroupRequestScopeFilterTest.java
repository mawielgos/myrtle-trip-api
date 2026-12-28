package com.myrtletrip.system.routing;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class GroupRequestScopeFilterTest {
    private static final UUID GROUP = UUID.fromString("de3846bb-5b7f-4988-bc87-bb071b728424");
    private static final String TENANT_DB = "fixture_a";
    private static final String SYSTEM_DB = "gem_system_e2e_test";
    private static final GroupDatabaseRouter.Identity USER =
            new GroupDatabaseRouter.Identity("trusted-issuer", "trusted-subject", false);

    private final DataSource registry = mock(DataSource.class);
    private final DataSource tenant = mock(DataSource.class);
    private final Connection registryConnection = mock(Connection.class);
    private final Connection tenantConnection = mock(Connection.class);
    private final PreparedStatement permission = mock(PreparedStatement.class);
    private final ResultSet route = mock(ResultSet.class);
    private final Statement markerStatement = mock(Statement.class);
    private final ResultSet marker = mock(ResultSet.class);
    private final AtomicReference<GroupDatabaseRouter.Identity> identity = new AtomicReference<>(USER);
    private final AtomicInteger resolutions = new AtomicInteger();
    private ScopedGroupDataSource scoped;
    private GroupRequestScope scope;
    private GroupRequestScopeFilter filter;

    @BeforeEach
    void setup() throws SQLException {
        when(registry.getConnection()).thenReturn(registryConnection);
        when(registryConnection.prepareStatement(anyString())).thenReturn(permission);
        when(permission.executeQuery()).thenReturn(route);
        when(route.next()).thenReturn(true, false);
        when(route.getString(1)).thenReturn("fixture-a");
        when(route.getString(2)).thenReturn(TENANT_DB);
        when(tenant.getConnection()).thenReturn(tenantConnection);
        when(tenantConnection.createStatement()).thenReturn(markerStatement);
        when(markerStatement.executeQuery(anyString())).thenReturn(marker);
        when(marker.next()).thenReturn(true, false);
        when(marker.getString(1)).thenReturn(TENANT_DB);
        when(marker.getObject(2, UUID.class)).thenReturn(GROUP);
        var router = new GroupDatabaseRouter(registry, SYSTEM_DB,
                Map.of("fixture-a", new GroupDatabaseRouter.GroupPool(GROUP, TENANT_DB, tenant)));
        scoped = new ScopedGroupDataSource(router);
        scope = new GroupRequestScope(scoped);
        filter = new GroupRequestScopeFilter(scope, () -> {
            resolutions.incrementAndGet();
            return identity.get();
        });
    }

    private MockHttpServletRequest request() {
        var request = new MockHttpServletRequest("GET", "/api/trips");
        request.setDispatcherType(DispatcherType.REQUEST);
        return request;
    }

    private MockHttpServletRequest selected() {
        var request = request();
        request.addHeader(GroupRequestScope.GROUP_HEADER, GROUP.toString());
        return request;
    }

    private MockHttpServletResponse denied(MockHttpServletRequest request, int status)
            throws ServletException, IOException {
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (r,s) -> fail("Denied request reached application chain."));
        assertEquals(status, response.getStatus());
        assertEquals("no-store", response.getHeader("Cache-Control"));
        assertFalse(response.getContentAsString().contains("fixture"));
        return response;
    }

    private void noScope() {
        assertEquals("28000", assertThrows(SQLException.class, scoped::getConnection).getSQLState());
    }

    @Test void anonymousCannotSupplyIdentityOrMfaInHeadersOrParams() throws Exception {
        identity.set(null);
        var request = selected();
        request.addHeader("X-GEM-Issuer", "forged-issuer");
        request.addHeader("X-GEM-Subject", "forged-subject");
        request.addHeader("X-GEM-MFA", "VERIFIED");
        request.addParameter("systemAdmin", "true");
        denied(request, 401);
        verifyNoInteractions(registry, tenant);
        noScope();
    }

    @Test void missingSelectionDoesNotDefaultOrUseQueryParameter() throws Exception {
        var request = request();
        request.addParameter("groupId", GROUP.toString());
        denied(request, 400);
        verifyNoInteractions(registry, tenant);
    }

    @ParameterizedTest
    @ValueSource(strings={"", "abc", "1-1-1-1-1", "DE3846BB-5B7F-4988-BC87-BB071B728424",
            " de3846bb-5b7f-4988-bc87-bb071b728424", "de3846bb-5b7f-4988-bc87-bb071b728424,other"})
    void noncanonicalOrJoinedSelectionDeniedBeforeDatabase(String value) throws Exception {
        var request = request();
        request.addHeader(GroupRequestScope.GROUP_HEADER, value);
        denied(request, 400);
        verifyNoInteractions(registry, tenant);
    }

    @Test void repeatedSelectionDeniedEvenIfBothValuesTheSame() throws Exception {
        var request = selected();
        request.addHeader(GroupRequestScope.GROUP_HEADER, GROUP.toString());
        denied(request, 400);
        verifyNoInteractions(registry, tenant);
    }

    @Test void wrongGroupDeniedBeforeTenantPoolBorrow() throws Exception {
        var request = request();
        request.addHeader(GroupRequestScope.GROUP_HEADER, UUID.randomUUID().toString());
        denied(request, 403);
        verifyNoInteractions(tenant);
        noScope();
    }

    @Test void activeScopeAvailableOnlyDuringChainAndVerifiedServerIdentityUsed() throws Exception {
        var request = selected();
        request.addHeader("X-GEM-Subject", "forged-subject");
        request.addHeader("X-GEM-MFA", "true");
        request.addParameter("groupId", UUID.randomUUID().toString());
        var response = new MockHttpServletResponse();
        noScope();
        filter.doFilter(request, response, (r,s) -> {
            try (var connection = scoped.getConnection()) {
                assertSame(tenantConnection, connection);
            } catch (SQLException ex) {
                throw new ServletException(ex);
            }
            assertFalse(r.isAsyncSupported());
        });
        assertEquals(200, response.getStatus());
        assertEquals("no-store", response.getHeader("Cache-Control"));
        assertEquals(1, resolutions.get());
        verify(permission).setString(1, "trusted-issuer");
        verify(permission).setString(2, "trusted-subject");
        verify(permission).setObject(3, GROUP);
        verify(permission).setBoolean(5, false);
        verify(tenantConnection).close();
        noScope();
    }

    @Test void freshIdentityAndRegistryCheckedEveryRequest() throws Exception {
        var response = new MockHttpServletResponse();
        filter.doFilter(selected(), response, (r,s) -> {});
        assertEquals(200, response.getStatus());
        identity.set(new GroupDatabaseRouter.Identity("trusted-issuer", "trusted-subject", true));
        when(route.next()).thenReturn(false);
        denied(selected(), 403);
        assertEquals(2, resolutions.get());
        verify(registry, times(2)).getConnection();
        verify(permission).setBoolean(5, true);
        verifyNoInteractions(tenant);
        noScope();
    }

    @Test void deniedRegistryResultNeverReachesChainEvenWithMfa() throws Exception {
        identity.set(new GroupDatabaseRouter.Identity("trusted-issuer", "trusted-subject", true));
        when(route.next()).thenReturn(false);
        denied(selected(), 403);
        verifyNoInteractions(tenant);
        noScope();
    }

    @Test void registryFailureReturnsGenericUnavailableAndNoFallback() throws Exception {
        when(registry.getConnection()).thenThrow(new SQLException("secret database details"));
        var response = denied(selected(), 503);
        assertFalse(response.getContentAsString().contains("secret database details"));
        verifyNoInteractions(tenant);
        noScope();
    }

    @Test void checkedServletFailurePropagatesAndScopeClears() throws Exception {
        var problem = new ServletException("fixture failure");
        var actual = assertThrows(ServletException.class,
                () -> filter.doFilter(selected(), new MockHttpServletResponse(), (r,s) -> { throw problem; }));
        assertSame(problem, actual);
        noScope();
        when(route.next()).thenReturn(true, false);
        filter.doFilter(selected(), new MockHttpServletResponse(), (r,s) -> {});
        verify(registry, times(2)).getConnection();
        noScope();
    }

    @Test void ioFailurePropagatesAndScopeClears() {
        var problem = new IOException("fixture io failure");
        assertSame(problem, assertThrows(IOException.class,
                () -> filter.doFilter(selected(), new MockHttpServletResponse(), (r,s) -> { throw problem; })));
        noScope();
    }

    @Test void runtimeFailureAlsoClearsScope() {
        assertThrows(IllegalStateException.class,
                () -> filter.doFilter(selected(), new MockHttpServletResponse(), (r,s) -> {
                    throw new IllegalStateException("fixture downstream failure");
                }));
        noScope();
    }

    @Test void wrapperPreventsStartingAsync() throws Exception {
        var request = selected();
        request.setAsyncSupported(true);
        filter.doFilter(request, new MockHttpServletResponse(), (r,s) -> {
            assertFalse(r.isAsyncSupported());
            assertThrows(IllegalStateException.class, r::startAsync);
            assertThrows(IllegalStateException.class, () -> r.startAsync(r,s));
        });
        assertFalse(request.isAsyncStarted());
        noScope();
    }

    @ParameterizedTest
    @ValueSource(strings={"ASYNC","FORWARD","INCLUDE","ERROR"})
    void redispatchDeniedWithoutResolvingIdentityOrBorrowingDatabase(String dispatcher) throws Exception {
        var request = selected();
        request.setDispatcherType(DispatcherType.valueOf(dispatcher));
        denied(request, 403);
        assertEquals(0, resolutions.get());
        verifyNoInteractions(registry, tenant);
    }

    @Test void existingSpringResourceFailsClosedBeforeApplication() {
        var resource = new Object();
        TransactionSynchronizationManager.bindResource(resource, new Object());
        try {
            assertThrows(IllegalStateException.class,
                    () -> filter.doFilter(selected(), new MockHttpServletResponse(), (r,s) -> fail()));
            verifyNoInteractions(registry, tenant);
        } finally {
            TransactionSynchronizationManager.unbindResource(resource);
        }
        noScope();
    }

    @Test void directBoundaryRequiresIdentityBeforeSelection() {
        assertThrows(GroupRequestScope.Unauthenticated.class,
                () -> scope.inRequest(null, null, () -> fail()));
        verifyNoInteractions(registry, tenant);
    }

    @Test void directBoundaryRejectsNullAndMultipleSelection() {
        assertThrows(GroupRequestScope.InvalidSelection.class,
                () -> scope.inRequest(USER, null, () -> fail()));
        assertThrows(GroupRequestScope.InvalidSelection.class,
                () -> scope.inRequest(USER, List.of(GROUP.toString(), GROUP.toString()), () -> fail()));
        verifyNoInteractions(registry, tenant);
    }
}
