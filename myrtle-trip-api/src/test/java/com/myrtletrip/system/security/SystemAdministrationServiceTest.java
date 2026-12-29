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
    private static final String INVITED_EMAIL = "commissioner@example.invalid";
    private static final String INVITED_SUBJECT = "new-provider-subject";
    private final CommissionerInvitationGateway invitationGateway = mock(CommissionerInvitationGateway.class);

    private SystemAdministrationService invitationService() {
        when(invitationGateway.enabled()).thenReturn(true);
        when(invitationGateway.issuer()).thenReturn(CALLER.identity().issuer());
        return new SystemAdministrationService(registry,mapping,DevMfaPolicy.required(),List.of(),slot -> false,invitationGateway);
    }

    private void existingGroups() throws Exception {
        var result=rows("SELECT group_id FROM public.gem_group");
        when(result.next()).thenReturn(true,false);
        when(result.getObject(1,UUID.class)).thenReturn(GROUP);
    }

    private void count(String sql,long count) throws Exception {
        var result=rows(sql);
        when(result.next()).thenReturn(true,false);
        when(result.getLong(1)).thenReturn(count);
    }

    private void newInvitation() throws Exception {
        existingGroups();
        count("SELECT count(*) FROM public.gem_admin_user WHERE lower(email)",0);
        count("SELECT count(*) FROM public.gem_admin_access_request WHERE lower(verified_email)",0);
        when(invitationGateway.create(INVITED_EMAIL)).thenReturn(INVITED_SUBJECT);
    }

    @Test void invitesRequireActiveSystemAdministratorAndMfaBeforeProviderCall() throws Exception {
        var svc = invitationService();
        var request = new InviteCommissioner("Test",INVITED_EMAIL,List.of(GROUP));
        assertEquals(403,assertThrows(Failure.class,()->svc.inviteCommissioner(new Caller(CALLER.identity(),false),request)).status);
        var result=rows("WHERE identity_issuer=? AND identity_subject=? AND active AND system_admin");
        when(result.next()).thenReturn(false);
        assertEquals(403,assertThrows(Failure.class,()->svc.inviteCommissioner(CALLER,request)).status);
        verify(invitationGateway,never()).create(any());
        verify(invitationGateway,never()).send(any(),any());
    }

    @Test void invitationsAreDisabledUnlessExplicitlyConfigured() throws Exception {
        administrator();
        assertEquals(409,assertThrows(Failure.class,()->service.inviteCommissioner(CALLER,
                new InviteCommissioner("Test",INVITED_EMAIL,List.of(GROUP)))).status);
        verify(connection,never()).prepareStatement(startsWith("INSERT"));
    }

    @Test void commissionerMustHaveAtLeastOneAssignment() throws Exception {
        administrator();
        existingGroups();
        var svc = invitationService();
        assertEquals(400,assertThrows(Failure.class,()->svc.inviteCommissioner(CALLER,
                new InviteCommissioner("Test",INVITED_EMAIL,List.of()))).status);
        verify(invitationGateway,never()).create(any());
    }

    @Test void duplicateEmailUsesExistingRegistryAccountWithoutCallingCognito() throws Exception {
        administrator();
        existingGroups();
        count("SELECT count(*) FROM public.gem_admin_user WHERE lower(email)",1);
        var svc=invitationService();
        assertEquals(409,assertThrows(Failure.class,()->svc.inviteCommissioner(CALLER,
                new InviteCommissioner("Test","COMMISSIONER@example.invalid",List.of(GROUP)))).status);
        verify(invitationGateway,never()).create(any());
    }

    @Test void accessRequestCannotBeBypassedByInvitingSameEmail() throws Exception {
        administrator();
        existingGroups();
        count("SELECT count(*) FROM public.gem_admin_user WHERE lower(email)",0);
        count("SELECT count(*) FROM public.gem_admin_access_request WHERE lower(verified_email)",1);
        var svc=invitationService();
        assertEquals(409,assertThrows(Failure.class,()->svc.inviteCommissioner(CALLER,
                new InviteCommissioner("Test",INVITED_EMAIL,List.of(GROUP)))).status);
        verify(invitationGateway,never()).create(any());
    }

    @Test void existingProviderIdentityIsNeverBoundToNewRegistryAccount() throws Exception {
        administrator();
        var svc=invitationService();
        newInvitation();
        when(invitationGateway.create(INVITED_EMAIL)).thenThrow(new Failure(409,"Existing identity"));
        assertEquals(409,assertThrows(Failure.class,()->svc.inviteCommissioner(CALLER,
                new InviteCommissioner("Test",INVITED_EMAIL,List.of(GROUP)))).status);
        verify(connection,never()).prepareStatement(startsWith("INSERT"));
        verify(invitationGateway,never()).send(any(),any());
    }

    @Test void registryFailureNeverSendsProviderPassword() throws Exception {
        administrator();
        var svc=invitationService();
        newInvitation();
        when(connection.prepareStatement(contains("INSERT INTO public.gem_admin_user"))).thenThrow(new SQLException("fixture"));
        assertEquals(503,assertThrows(Failure.class,()->svc.inviteCommissioner(CALLER,
                new InviteCommissioner("Test",INVITED_EMAIL,List.of(GROUP)))).status);
        verify(invitationGateway).create(INVITED_EMAIL);
        verify(invitationGateway,never()).send(any(),any());
        verify(connection).rollback();
        verify(connection,never()).commit();
    }

    @Test void initialEmailIsRequestedOnlyAfterCommittedIdentityAndAssignments() throws Exception {
        assertInviteDelivery(false);
    }

    @Test void deliveryFailureKeepsCommittedAccountAndReportsResendOption() throws Exception {
        assertInviteDelivery(true);
    }

    private void assertInviteDelivery(boolean fails) throws Exception {
        var admin=rows("WHERE identity_issuer=? AND identity_subject=? AND active AND system_admin");
        when(admin.next()).thenReturn(true,false,true,false);
        when(admin.getObject(1,UUID.class)).thenReturn(ADMIN);
        var svc=invitationService();
        newInvitation();
        var insert=mock(PreparedStatement.class);
        when(connection.prepareStatement(contains("INSERT INTO public.gem_admin_user"))).thenReturn(insert);
        var current=rows("SELECT group_id FROM public.gem_group_commissioner WHERE admin_user_id");
        when(current.next()).thenReturn(false);
        var group=rows("SELECT display_name,status,connection_ref,expected_database_name,updated_at");
        when(group.next()).thenReturn(true,false);
        when(group.getString(1)).thenReturn("Myrtle");
        when(group.getObject(5,OffsetDateTime.class)).thenReturn(STAMP);
        var assignment=mock(PreparedStatement.class);
        when(connection.prepareStatement(contains("INSERT INTO public.gem_group_commissioner"))).thenReturn(assignment);
        when(connection.prepareStatement(contains("INSERT INTO public.gem_system_audit"))).thenReturn(mock(PreparedStatement.class));
        var account=rows("SELECT identity_issuer,identity_subject,email,display_name,active,system_admin");
        when(account.next()).thenReturn(true,false);
        when(account.getString(1)).thenReturn(CALLER.identity().issuer());
        when(account.getString(2)).thenReturn(INVITED_SUBJECT);
        when(account.getString(3)).thenReturn(INVITED_EMAIL);
        when(account.getString(4)).thenReturn("Test");
        when(account.getBoolean(5)).thenReturn(true);
        when(account.getString(7)).thenReturn("AWAITING_FIRST_SIGN_IN");
        count("SELECT count(*) FROM public.gem_group_commissioner WHERE admin_user_id",1);
        if (fails) doThrow(new Failure(503,"Provider unavailable")).when(invitationGateway).send(INVITED_SUBJECT,INVITED_EMAIL);
        var result=svc.inviteCommissioner(CALLER,new InviteCommissioner("Test",INVITED_EMAIL,List.of(GROUP)));
        assertTrue(result.message().contains(fails ? "not confirmed" : "accepted"));
        verify(insert).setObject(2,CALLER.identity().issuer());
        verify(insert).setObject(3,INVITED_SUBJECT);
        verify(assignment).setObject(1,GROUP);
        var order=inOrder(invitationGateway,insert,assignment,connection);
        order.verify(invitationGateway).create(INVITED_EMAIL);
        order.verify(insert).executeUpdate();
        order.verify(assignment).executeUpdate();
        order.verify(connection).commit();
        order.verify(invitationGateway).send(INVITED_SUBJECT,INVITED_EMAIL);
        if (fails) verify(connection).rollback();
        else verify(connection,times(2)).commit();
    }

    @Test void resendCannotTargetSystemAdministratorOrInactiveAccount() throws Exception {
        administrator();
        var svc=invitationService();
        var account=rows("SELECT identity_issuer,identity_subject,email,display_name,active,system_admin");
        when(account.next()).thenReturn(true,false);
        when(account.getBoolean(5)).thenReturn(false);
        when(account.getString(7)).thenReturn("AWAITING_FIRST_SIGN_IN");
        assertEquals(409,assertThrows(Failure.class,()->svc.resendInvitation(CALLER,GROUP)).status);
        verify(invitationGateway,never()).send(any(),any());
    }

    @Test void previouslyAcceptedAndNonInvitedAccountsCannotReceiveInitialInvitation() throws Exception {
        var admin=rows("WHERE identity_issuer=? AND identity_subject=? AND active AND system_admin");
        when(admin.next()).thenReturn(true,false,true,false);
        when(admin.getObject(1,UUID.class)).thenReturn(ADMIN);
        var svc=invitationService();
        var account=rows("SELECT identity_issuer,identity_subject,email,display_name,active,system_admin");
        when(account.next()).thenReturn(true,false,true,false);
        when(account.getString(1)).thenReturn(CALLER.identity().issuer());
        when(account.getString(2)).thenReturn(INVITED_SUBJECT);
        when(account.getString(3)).thenReturn(INVITED_EMAIL);
        when(account.getBoolean(5)).thenReturn(true);
        when(account.getString(7)).thenReturn("ACCEPTED","NOT_APPLICABLE");
        var groupCount=rows("SELECT count(*) FROM public.gem_group_commissioner WHERE admin_user_id");
        when(groupCount.next()).thenReturn(true,false,true,false);
        when(groupCount.getLong(1)).thenReturn(1L);
        for (int i=0;i<2;i++) assertEquals(409,assertThrows(Failure.class,()->svc.resendInvitation(CALLER,GROUP)).status);
        verify(invitationGateway,never()).send(any(),any());
    }

    @Test void firstAuthorizedAccessRecordsOneAcceptanceWithoutChangingAccountOrAssignments() throws Exception {
        var pending=rows("WHERE u.identity_issuer=? AND u.identity_subject=? AND u.active");
        // First lookup finds the pending invitation; the second no longer does.
        when(pending.next()).thenReturn(true,false,false);
        when(pending.getObject(1,UUID.class)).thenReturn(GROUP);
        when(pending.getString(2)).thenReturn("Commissioner");
        var audit=mock(PreparedStatement.class);
        when(connection.prepareStatement(contains("INSERT INTO public.gem_system_audit"))).thenReturn(audit);
        var identity=new CognitoIdentity(CALLER.identity().issuer(),INVITED_SUBJECT,null);
        service.recordInvitationAcceptance(identity);
        service.recordInvitationAcceptance(identity);
        verify(audit).setObject(2,GROUP);
        verify(audit).setObject(3,"INVITATION_ACCEPTED");
        verify(audit).setObject(4,GROUP);
        verify(audit,times(1)).executeUpdate();
        verify(connection,never()).prepareStatement(contains("UPDATE public.gem_admin_user"));
        verify(connection,never()).prepareStatement(contains("INSERT INTO public.gem_group_commissioner"));
        verify(connection,times(2)).commit();
    }

    @Test void nonInvitedOrInactiveIdentityDoesNotGenerateAcceptance() throws Exception {
        var pending=rows("WHERE u.identity_issuer=? AND u.identity_subject=? AND u.active");
        when(pending.next()).thenReturn(false);
        service.recordInvitationAcceptance(CALLER.identity());
        verify(connection,never()).prepareStatement(contains("INSERT INTO public.gem_system_audit"));
    }

    @Test void normalizesAndValidatesInvitationAddress() {
        assertEquals(INVITED_EMAIL,invitationEmail("  COMMISSIONER@Example.Invalid "));
        for (String email : List.of("bad","a@b","a..b@x.com","a@x.com\nB@y.com","a@-x.com"))
            assertThrows(Failure.class,()->invitationEmail(email));
    }

    @Test void validatedNameRejectsBlankAndControlCharacters() {
        assertEquals("New group",name(" New group "));
        assertThrows(Failure.class,()->name(" "));
        assertThrows(Failure.class,()->name("New\nGroup"));
    }
}
