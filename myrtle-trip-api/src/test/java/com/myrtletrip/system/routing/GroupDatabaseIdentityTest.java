package com.myrtletrip.system.routing;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GroupDatabaseIdentityTest {
    private static final String DB = "group_a";
    private static final UUID GROUP = UUID.randomUUID();
    private final Connection connection = mock(Connection.class);
    private final Statement dbStatement = mock(Statement.class);
    private final Statement lockStatement = mock(Statement.class);
    private final Statement markerStatement = mock(Statement.class);
    private final PreparedStatement insert = mock(PreparedStatement.class);
    private final ResultSet db = mock(ResultSet.class);
    private final ResultSet marker = mock(ResultSet.class);

    @BeforeEach
    void setup() throws SQLException {
        when(connection.createStatement()).thenReturn(dbStatement, lockStatement, markerStatement);
        when(dbStatement.executeQuery("SELECT current_database()")).thenReturn(db);
        when(db.next()).thenReturn(true, false);
        when(db.getString(1)).thenReturn(DB);
        when(connection.prepareStatement(anyString())).thenReturn(insert);
        when(markerStatement.executeQuery(anyString())).thenReturn(marker);
        when(marker.next()).thenReturn(true, false);
        when(marker.getString(1)).thenReturn(DB);
        when(marker.getObject(2, UUID.class)).thenReturn(GROUP);
    }

    @Test
    void provisionRequiresExplicitTransaction() throws SQLException {
        when(connection.getAutoCommit()).thenReturn(true);
        assertThrows(IllegalStateException.class, () -> GroupDatabaseIdentity.provision(connection, DB, GROUP));
        verify(connection, never()).createStatement();
        verify(connection, never()).prepareStatement(anyString());
    }

    @Test
    void provisionRejectsWrongDatabaseBeforeWrite() throws SQLException {
        when(db.getString(1)).thenReturn("wrong_db");
        assertThrows(GroupDatabaseRouter.AccessDenied.class,
                () -> GroupDatabaseIdentity.provision(connection, DB, GROUP));
        verifyNoInteractions(lockStatement, insert);
    }

    @Test
    void provisionLocksInsertsOnlyIfAbsentAndVerifies() throws SQLException {
        GroupDatabaseIdentity.provision(connection, DB, GROUP);
        verify(lockStatement).execute("LOCK TABLE public.gem_group_identity IN SHARE ROW EXCLUSIVE MODE");
        verify(connection).prepareStatement(contains("WHERE NOT EXISTS"));
        verify(insert).setObject(1, GROUP);
        verify(insert).executeUpdate();
        verify(marker).getObject(2, UUID.class);
        verify(connection, never()).commit();
    }

    @Test
    void provisionRejectsDifferentExistingMarker() throws SQLException {
        when(marker.getObject(2, UUID.class)).thenReturn(UUID.randomUUID());
        assertThrows(GroupDatabaseRouter.AccessDenied.class,
                () -> GroupDatabaseIdentity.provision(connection, DB, GROUP));
        verify(connection).prepareStatement(contains("WHERE NOT EXISTS"));
        verify(connection, never()).commit();
    }
}
