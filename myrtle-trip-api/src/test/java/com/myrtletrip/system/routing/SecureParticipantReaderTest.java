package com.myrtletrip.system.routing;

import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SecureParticipantReaderTest {
    private final DataSource registry = mock(DataSource.class);
    private final DataSource group = mock(DataSource.class);
    private final SecureParticipantReader reader = new SecureParticipantReader(registry, group);
    private static final String TOKEN = "A".repeat(43);

    @Test void invalidGroupAndTokenNeverBorrowAConnection() throws Exception {
        assertTrue(reader.read(null,TOKEN).isEmpty());
        assertTrue(reader.read("not valid",TOKEN).isEmpty());
        assertTrue(reader.read("myrtle-beach","bad").isEmpty());
        assertTrue(reader.read("myrtle-beach",null).isEmpty());
        verifyNoInteractions(registry,group);
    }

    private void active(boolean active) throws Exception {
        var c=mock(Connection.class);
        var statement=mock(PreparedStatement.class);
        var rows=mock(ResultSet.class);
        when(registry.getConnection()).thenReturn(c);
        when(c.prepareStatement(anyString())).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(rows);
        when(rows.next()).thenReturn(active,false);
        when(rows.getObject(1,UUID.class)).thenReturn(RoutedDevPools.GROUP_ID);
        when(rows.getString(2)).thenReturn(RoutedDevPools.CONNECTION_REF);
        when(rows.getString(3)).thenReturn(RoutedDevPools.GROUP_DB);
    }

    @Test void suspendedOrUnmappedGroupNeverBorrowsGroupConnection() throws Exception {
        active(false);
        assertTrue(reader.read("myrtle-beach",TOKEN).isEmpty());
        verifyNoInteractions(group);
    }

    @Test void otherGroupCannotBorrowMyrtlePoolEvenWithValidToken() throws Exception {
        active(true);
        var c=registry.getConnection();
        var statement=c.prepareStatement("fixture");
        var rows=statement.executeQuery();
        when(rows.getObject(1,UUID.class)).thenReturn(new DevGroupSlot(1).id());
        assertTrue(reader.read("other-group",TOKEN).isEmpty());
        verifyNoInteractions(group);
    }

    @Test void writeCapableConnectionNeverQueriesSnapshot() throws Exception {
        active(true);
        var c=mock(Connection.class);
        when(group.getConnection()).thenReturn(c);
        when(c.isReadOnly()).thenReturn(false);
        assertTrue(reader.read("myrtle-beach",TOKEN).isEmpty());
        verify(c,never()).createStatement();
        verify(c,never()).prepareStatement(anyString());
        verify(c).close();
    }

    @Test void mismatchedPhysicalIdentityNeverQueriesSnapshot() throws Exception {
        active(true);
        var c=mock(Connection.class);
        var statement=mock(Statement.class);
        var rows=mock(ResultSet.class);
        when(group.getConnection()).thenReturn(c);
        when(c.isReadOnly()).thenReturn(true);
        when(c.createStatement()).thenReturn(statement);
        when(statement.executeQuery(anyString())).thenReturn(rows);
        when(rows.next()).thenReturn(true);
        when(rows.getString(1)).thenReturn(RoutedDevPools.GROUP_DB);
        when(rows.getObject(2,UUID.class)).thenReturn(UUID.randomUUID());
        assertTrue(reader.read("myrtle-beach",TOKEN).isEmpty());
        verify(c,never()).prepareStatement(anyString());
        verify(c).close();
    }
}
