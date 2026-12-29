package com.myrtletrip.system.security;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.myrtletrip.system.security.SystemAdministrationService.Failure;

class CognitoDevInvitationGatewayTest {
    private static final String EMAIL="test@example.invalid", SUBJECT="provider-subject";
    private final CognitoDevSettings settings=CognitoDevSettingsTest.settings();
    private final CognitoIdentityProviderClient client=mock(CognitoIdentityProviderClient.class);
    private final CognitoDevInvitationGateway gateway=new CognitoDevInvitationGateway(settings,client,()->{});
    private List<AttributeType> attrs(String subject,String email) {
        return List.of(AttributeType.builder().name("sub").value(subject).build(),
                AttributeType.builder().name("email").value(email).build());
    }
    private AdminCreateUserResponse created() {
        return AdminCreateUserResponse.builder().user(UserType.builder().username(SUBJECT).enabled(true)
                .userStatus(UserStatusType.FORCE_CHANGE_PASSWORD).attributes(attrs(SUBJECT,EMAIL)).build()).build();
    }
    private void account(String subject,String email,UserStatusType status,boolean enabled) {
        when(client.adminGetUser(any(AdminGetUserRequest.class))).thenReturn(AdminGetUserResponse.builder()
                .username(SUBJECT).enabled(enabled).userStatus(status).userAttributes(attrs(subject,email)).build());
    }

    @Test void disabledWithoutExplicitNamedProfileAndRejectsDefaultProfile() {
        var env = new org.springframework.mock.env.MockEnvironment();
        assertFalse(CognitoDevInvitationGateway.from(env,settings).enabled());
        assertThrows(IllegalArgumentException.class,()->CognitoDevInvitationGateway.from(
                env.withProperty("GEM_DEV_INVITATION_AWS_PROFILE","default"),settings));
    }

    @Test void createsNewIdentityWithoutSendingEmailOrSettingVerifiedEmail() {
        when(client.adminCreateUser(any(AdminCreateUserRequest.class))).thenReturn(created());
        assertEquals(SUBJECT,gateway.create(EMAIL));
        verify(client).adminCreateUser(argThat((AdminCreateUserRequest request)->request.userPoolId().equals(settings.userPoolId())
                && request.username().equals(EMAIL) && request.messageAction()==MessageActionType.SUPPRESS
                && !request.forceAliasCreation() && request.temporaryPassword()==null
                && request.desiredDeliveryMediums().equals(List.of(DeliveryMediumType.EMAIL))
                && request.userAttributes().size()==1 && "email".equals(request.userAttributes().getFirst().name())));
    }

    @Test void duplicateIdentityNotLookedUpOrAdopted() {
        when(client.adminCreateUser(any(AdminCreateUserRequest.class)))
                .thenThrow(UsernameExistsException.builder().message("provider-sensitive-message").build());
        var failure=assertThrows(Failure.class,()->gateway.create(EMAIL));
        assertEquals(409,failure.status);
        assertFalse(failure.getMessage().contains("provider-sensitive"));
        verify(client,never()).adminGetUser(any(AdminGetUserRequest.class));
    }

    @Test void sendsOnlyToExistingImmutablePendingIdentity() {
        account(SUBJECT,EMAIL,UserStatusType.FORCE_CHANGE_PASSWORD,true);
        when(client.adminCreateUser(any(AdminCreateUserRequest.class))).thenReturn(created());
        gateway.send(SUBJECT,EMAIL);
        var order = inOrder(client);
        order.verify(client).adminGetUser(argThat((AdminGetUserRequest request)->request.userPoolId().equals(settings.userPoolId()) && request.username().equals(EMAIL)));
        order.verify(client).adminCreateUser(argThat((AdminCreateUserRequest request)->request.userPoolId().equals(settings.userPoolId())
                && request.username().equals(EMAIL) && request.messageAction()==MessageActionType.RESEND &&
                request.desiredDeliveryMediums().equals(List.of(DeliveryMediumType.EMAIL)) && request.userAttributes().isEmpty()
                && !request.forceAliasCreation() && request.temporaryPassword()==null));
        order.verifyNoMoreInteractions();
    }

    @Test void neverResetsAcceptedDisabledChangedOrMismatchedAccounts() {
        account(SUBJECT,EMAIL,UserStatusType.CONFIRMED,true);
        assertEquals(409,assertThrows(Failure.class,()->gateway.send(SUBJECT,EMAIL)).status);
        account(SUBJECT,EMAIL,UserStatusType.FORCE_CHANGE_PASSWORD,false);
        assertEquals(409,assertThrows(Failure.class,()->gateway.send(SUBJECT,EMAIL)).status);
        account("different",EMAIL,UserStatusType.FORCE_CHANGE_PASSWORD,true);
        assertEquals(409,assertThrows(Failure.class,()->gateway.send(SUBJECT,EMAIL)).status);
        account(SUBJECT,"different@example.invalid",UserStatusType.FORCE_CHANGE_PASSWORD,true);
        assertEquals(409,assertThrows(Failure.class,()->gateway.send(SUBJECT,EMAIL)).status);
        verify(client,never()).adminCreateUser(any(AdminCreateUserRequest.class));
    }

    @Test void emailNowResolvingToAnotherImmutableIdentityDoesNotResend() {
        when(client.adminGetUser(any(AdminGetUserRequest.class))).thenReturn(AdminGetUserResponse.builder()
                .username("replacement-subject").enabled(true).userStatus(UserStatusType.FORCE_CHANGE_PASSWORD)
                .userAttributes(attrs("replacement-subject",EMAIL)).build());
        assertEquals(409,assertThrows(Failure.class,()->gateway.send(SUBJECT,EMAIL)).status);
        verify(client,never()).adminCreateUser(any(AdminCreateUserRequest.class));
    }

    @Test void providerResendResponseWithDifferentIdentityIsNotReportedAsSuccessOrRetried() {
        account(SUBJECT,EMAIL,UserStatusType.FORCE_CHANGE_PASSWORD,true);
        when(client.adminCreateUser(any(AdminCreateUserRequest.class))).thenReturn(AdminCreateUserResponse.builder()
                .user(UserType.builder().username("replacement-subject").enabled(true)
                        .userStatus(UserStatusType.FORCE_CHANGE_PASSWORD)
                        .attributes(attrs("replacement-subject",EMAIL)).build()).build());
        assertEquals(503,assertThrows(Failure.class,()->gateway.send(SUBJECT,EMAIL)).status);
        verify(client,times(1)).adminCreateUser(any(AdminCreateUserRequest.class));
    }

    @Test void missingEmailIdentityNeverResends() {
        when(client.adminGetUser(any(AdminGetUserRequest.class)))
                .thenThrow(UserNotFoundException.builder().message("fixture").build());
        assertEquals(409,assertThrows(Failure.class,()->gateway.send(SUBJECT,EMAIL)).status);
        verify(client,never()).adminCreateUser(any(AdminCreateUserRequest.class));
    }

    @Test void providerFailureIsSanitized() {
        when(client.adminCreateUser(any(AdminCreateUserRequest.class)))
                .thenThrow(CognitoIdentityProviderException.builder().message("raw-secret-fixture").build());
        var failure=assertThrows(Failure.class,()->gateway.create(EMAIL));
        assertEquals(503,failure.status);
        assertFalse(failure.getMessage().contains("raw-secret-fixture"));
    }
}
