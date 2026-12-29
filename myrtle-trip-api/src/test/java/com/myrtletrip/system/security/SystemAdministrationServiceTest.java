package com.myrtletrip.system.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import javax.sql.DataSource;
import java.sql.*;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.myrtletrip.system.security.SystemAdministrationService.*;

class SystemAdministrationServiceTest {
    private static final UUID ADMIN = UUID.randomUUID(), GROUP = UUID.randomUUID();
    private static final Caller CALLER = new Caller(new CognitoIdentity("fixture-issuer","fixture-subject","fixture@example.invalid"),true);
    private static final OffsetDateTime STAMP = OffsetDateTime.parse("2026-12-28T00:00:00Z");
    private final DataSource registry=mock(DataSource.class);
    private final Connection connection=mock(Connection.class);
    private final Statement lock=mock(Statement.class);
    private final DatabaseMapping mapping=mock(DatabaseMapping.class);
    private final SystemAdministrationService service=new SystemAdministrationService(registry,mapping);

    @BeforeEach void setup() throws Exception {
        when(registry.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(lock);
    }
    private ResultSet rows(String sqlFragment) throws Exception {
        PreparedStatement statement=mock(PreparedStatement.class);
        ResultSet result=mock(ResultSet.class);
        when(connection.prepareStatement(contains(sqlFragment))).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(result);
        return result;
    }
    private void administrator() throws Exception {
        var result=rows("WHERE identity_issuer=? AND identity_subject=? AND active AND system_admin");
        when(result.next()).thenReturn(true,false);
        when(result.getObject(1,UUID.class)).thenReturn(ADMIN);
    }
    @Test void unverifiedMfaCannotQueryOrMutateRegistryRows() throws Exception {
        Failure failure=assertThrows(Failure.class,()->service.overview(new Caller(CALLER.identity(),false)));
        assertEquals(403,failure.status);
        verify(connection,never()).prepareStatement(anyString());
        verify(connection).rollback();
    }
    @Test void relaxedLocalPolicyStillRequiresActiveSystemAdminBeforeWrite() throws Exception {
        var relaxed = new SystemAdministrationService(registry,mapping,DevMfaPolicyTest.relaxed());
        var result=rows("WHERE identity_issuer=? AND identity_subject=? AND active AND system_admin");
        when(result.next()).thenReturn(false);
        assertEquals(403, assertThrows(Failure.class, () -> relaxed.createGroup(new Caller(CALLER.identity(),false),
                new CreateGroup("new-group","New group"))).status);
        verify(connection,never()).prepareStatement(startsWith("INSERT"));
        verify(connection).rollback();
    }

    @Test void relaxedLocalPolicyAllowsVerifiedAdminIdentityWithoutFakingMfa() throws Exception {
        var relaxed = new SystemAdministrationService(registry,mapping,DevMfaPolicyTest.relaxed());
        administrator();
        // Invalid slug is checked only after active-admin authorization, before any mutation.
        var failure = assertThrows(Failure.class, () -> relaxed.createGroup(new Caller(CALLER.identity(),false),
                new CreateGroup("not valid","New group")));
        assertEquals(400,failure.status);
        verify(connection,never()).prepareStatement(startsWith("INSERT"));
    }

    @Test void commissionerOrRevokedAdministratorCannotMutate() throws Exception {
        var result=rows("WHERE identity_issuer=? AND identity_subject=? AND active AND system_admin");
        when(result.next()).thenReturn(false);
        assertEquals(403,assertThrows(Failure.class,()->service.createGroup(CALLER,new CreateGroup("new-group","New group"))).status);
        verify(connection,never()).prepareStatement(startsWith("INSERT"));
        verify(connection).rollback();
        verifyNoInteractions(mapping);
    }
    @Test void noUnusedDatabaseMeansNoNewRegistryRow() throws Exception {
        administrator();
        assertEquals(409,assertThrows(Failure.class,()->service.createGroup(CALLER,
                new CreateGroup("new-group","New group"))).status);
        verify(connection,never()).prepareStatement(startsWith("INSERT"));
    }

    @Test void newGroupAllocatesOnlyServerVerifiedUnusedSlot() throws Exception {
        administrator();
        var slot = new com.myrtletrip.system.routing.DevGroupSlot(1);
        var slots = rows("SELECT group_id,connection_ref,expected_database_name");
        when(slots.next()).thenReturn(false);
        when(mapping.ready(slot.id(),slot.ref(),slot.database())).thenReturn(true);
        var insert = mock(PreparedStatement.class);
        when(connection.prepareStatement(contains("INSERT INTO public.gem_group("))).thenReturn(insert);
        when(connection.prepareStatement(contains("INSERT INTO public.gem_system_audit"))).thenReturn(mock(PreparedStatement.class));
        var service = new SystemAdministrationService(registry,mapping,DevMfaPolicy.required(),List.of(slot),s1 -> true);
        assertTrue(service.createGroup(CALLER,new CreateGroup("new-group","New group")).message().contains("Activate"));
        verify(insert).setObject(1,slot.id());
        verify(insert).setObject(4,slot.ref());
        verify(insert).setObject(5,slot.database());
        verify(connection).commit();
    }

    @Test void existingMappingCannotBeAllocatedAgainEvenIfEmpty() throws Exception {
        administrator();
        var slot = new com.myrtletrip.system.routing.DevGroupSlot(1);
        var used = rows("SELECT group_id,connection_ref,expected_database_name");
        when(used.next()).thenReturn(true,false);
        when(used.getObject(1,UUID.class)).thenReturn(slot.id());
        var service = new SystemAdministrationService(registry,mapping,DevMfaPolicy.required(),List.of(slot),s1 -> true);
        assertEquals(409,assertThrows(Failure.class,()->service.createGroup(CALLER,
                new CreateGroup("new-group","New group"))).status);
        verifyNoInteractions(mapping);
        verify(connection,never()).prepareStatement(startsWith("INSERT"));
    }

    @Test void selfDeactivationIsDeniedBeforeAnyWrite() throws Exception {
        administrator();
        var result=rows("SELECT active,system_admin,updated_at");
        when(result.next()).thenReturn(true,false);
        when(result.getBoolean(1)).thenReturn(true);
        when(result.getBoolean(2)).thenReturn(true);
        when(result.getObject(3,OffsetDateTime.class)).thenReturn(STAMP);
        assertEquals(409,assertThrows(Failure.class,()->service.editUser(CALLER,ADMIN,
                new EditUser("Admin",false,true,List.of(),STAMP.toInstant().toString()))).status);
        verify(connection,never()).prepareStatement(startsWith("UPDATE"));
        verify(connection).rollback();
    }
    @Test void provisioningGroupCannotActivateWithoutVerifiedMapping() throws Exception {
        administrator();
        var result=rows("SELECT display_name,status,connection_ref");
        when(result.next()).thenReturn(true,false);
        when(result.getString(1)).thenReturn("Draft");
        when(result.getString(2)).thenReturn("PROVISIONING");
        when(result.getObject(5,OffsetDateTime.class)).thenReturn(STAMP);
        assertEquals(409,assertThrows(Failure.class,()->service.changeGroupStatus(CALLER,GROUP,
                new GroupStatus("ACTIVE",STAMP.toInstant().toString()))).status);
        verify(mapping).ready(GROUP,null,null);
        verify(connection,never()).prepareStatement(startsWith("UPDATE"));
        verify(connection).rollback();
    }
    @Test void accessRequestCannotUseUnverifiedEmail() throws Exception {
        var caller=new Caller(new CognitoIdentity("issuer","subject",null),false);
        assertEquals(400,assertThrows(Failure.class,()->service.requestAccess(caller,new RequestAccess("Name"))).status);
        verify(connection,never()).prepareStatement(anyString());
        verify(connection).rollback();
    }
    @Test void validatedNameRejectsBlankAndControlCharacters() {
        assertEquals("New group",name(" New group "));
        assertThrows(Failure.class,()->name(" "));
        assertThrows(Failure.class,()->name("New\nGroup"));
    }
}
