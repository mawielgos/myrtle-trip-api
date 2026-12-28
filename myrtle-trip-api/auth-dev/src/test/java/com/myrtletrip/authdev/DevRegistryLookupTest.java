package com.myrtletrip.authdev;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class DevRegistryLookupTest {
    private Connection connection;
    private PreparedStatement statement;
    private ResultSet rows;
    private DevRegistryLookup lookup;

    @BeforeEach void setup() throws SQLException {
        connection = mock(Connection.class);
        statement = mock(PreparedStatement.class);
        rows = mock(ResultSet.class);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(rows);
        lookup = new DevRegistryLookup(() -> connection);
    }

    @Test void missingAccountReturnsEmptyAndClosesReadOnlyTransaction() throws SQLException {
        when(rows.next()).thenReturn(false);
        assertTrue(lookup.find("issuer", "subject").isEmpty());
        verify(statement).setString(1, "issuer");
        verify(statement).setString(2, "subject");
        var order = inOrder(connection);
        order.verify(connection).setReadOnly(true);
        order.verify(connection).setAutoCommit(false);
        order.verify(connection).prepareStatement(anyString());
        order.verify(connection).rollback();
        order.verify(connection).close();
        verify(connection, never()).commit();
    }
    @Test void queryRestrictsActiveAccountActiveGroupAndStableIdentity() throws SQLException {
        when(rows.next()).thenReturn(false);
        lookup.find("i", "s");
        var sql = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(connection).prepareStatement(sql.capture());
        assertTrue(sql.getValue().contains("a.identity_issuer=? AND a.identity_subject=? AND a.active"));
        assertTrue(sql.getValue().contains("g.status='ACTIVE'"));
        assertTrue(sql.getValue().contains("assignment.admin_user_id=a.admin_user_id"));
        assertTrue(sql.getValue().contains("current_database()='gem_system_dev'"));
        assertFalse(sql.getValue().contains("a.email"));
    }
    @Test void adminWithNoGroupRows() throws SQLException {
        when(rows.next()).thenReturn(true, false);
        when(rows.getBoolean(1)).thenReturn(true);
        var account = lookup.find("i", "s").orElseThrow();
        assertTrue(account.systemAdmin());
        assertTrue(account.groups().isEmpty());
    }
    @Test void decodesGroupOptionsAndAssignmentFlags() throws SQLException {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        when(rows.next()).thenReturn(true, true, false);
        when(rows.getBoolean(1)).thenReturn(true);
        when(rows.getObject(2, UUID.class)).thenReturn(a, b);
        when(rows.getString(3)).thenReturn("a", "b");
        when(rows.getString(4)).thenReturn("A", "B");
        when(rows.getBoolean(5)).thenReturn(true, false);
        var groups = lookup.find("i", "s").orElseThrow().groups();
        assertEquals(a, groups.getFirst().groupId());
        assertTrue(groups.getFirst().commissioner());
        assertEquals(b, groups.getLast().groupId());
        assertFalse(groups.getLast().commissioner());
    }
    @Test void failuresRollbackAndClose() throws SQLException {
        when(statement.executeQuery()).thenThrow(new SQLException("query failed"));
        assertThrows(SQLException.class, () -> lookup.find("i", "s"));
        verify(connection).rollback();
        verify(connection).close();
    }
    @Test void noPasswordIsUnavailableWithoutDatabaseCall() {
        assertThrows(SQLException.class, () -> DevRegistryLookup.local(null).find("i", "s"));
    }
}
