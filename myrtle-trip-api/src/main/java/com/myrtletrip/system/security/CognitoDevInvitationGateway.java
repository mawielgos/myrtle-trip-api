package com.myrtletrip.system.security;

import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.*;
import java.time.Duration;
import java.util.List;
import org.springframework.core.env.Environment;
import static com.myrtletrip.system.security.SystemAdministrationService.Failure;

/**
 * Explicit opt-in DEV provider. IAM must restrict this named profile to the
 * existing DEV user pool. No automatic retries on password generation/email.
 */
final class CognitoDevInvitationGateway implements CommissionerInvitationGateway {
    private final CognitoDevSettings settings;
    private final CognitoIdentityProviderClient client;
    private final Runnable closeCredentials;

    CognitoDevInvitationGateway(CognitoDevSettings settings, CognitoIdentityProviderClient client,
                               Runnable closeCredentials) {
        this.settings = settings;
        this.client = client;
        this.closeCredentials = closeCredentials;
    }

    static CommissionerInvitationGateway from(Environment environment, CognitoDevSettings settings) {
        String profile = environment.getProperty("GEM_DEV_INVITATION_AWS_PROFILE", "").strip();
        if (profile.isEmpty()) return CommissionerInvitationGateway.disabled();
        if ("default".equalsIgnoreCase(profile) || !profile.matches("[a-zA-Z0-9_-]{1,64}"))
            throw new IllegalArgumentException("Use a dedicated named DEV invitation AWS profile.");
        var credentials = ProfileCredentialsProvider.create(profile);
        try {
            var client = CognitoIdentityProviderClient.builder()
                    .region(Region.of(settings.region()))
                    .credentialsProvider(credentials)
                    .overrideConfiguration(b -> b.apiCallTimeout(Duration.ofSeconds(12))
                            .apiCallAttemptTimeout(Duration.ofSeconds(10))
                            .retryStrategy(r -> r.maxAttempts(1)))
                    .build();
            return new CognitoDevInvitationGateway(settings, client, credentials::close);
        } catch (RuntimeException failed) {
            credentials.close();
            throw failed;
        }
    }

    @Override public boolean enabled() { return true; }
    @Override public String issuer() { return settings.issuer(); }

    @Override public String create(String email) {
        try {
            var response = client.adminCreateUser(AdminCreateUserRequest.builder()
                    .userPoolId(settings.userPoolId()).username(email)
                    .userAttributes(AttributeType.builder().name("email").value(email).build())
                    .desiredDeliveryMediums(DeliveryMediumType.EMAIL)
                    .forceAliasCreation(false).messageAction(MessageActionType.SUPPRESS).build());
            var user = response.user();
            if (user == null || !Boolean.TRUE.equals(user.enabled()) ||
                    user.userStatus() != UserStatusType.FORCE_CHANGE_PASSWORD ||
                    !email.equalsIgnoreCase(attribute(user.attributes(), "email")))
                throw uncertain();
            String subject = attribute(user.attributes(), "sub");
            if (!validSubject(subject) || !subject.equals(user.username())) throw uncertain();
            return subject;
        } catch (UsernameExistsException | AliasExistsException existing) {
            // Never attach an existing Cognito identity by email.
            throw new Failure(409, "This email already has a Cognito account. Use the existing administrator or signed-in access request.");
        } catch (SdkException failure) {
            // No provider messages, passwords, credential paths or tokens returned/logged.
            throw uncertain();
        }
    }

    @Override public void send(String subject, String email) {
        if (!validSubject(subject)) throw new Failure(409, "This is not a supported DEV invitation identity.");
        try {
            // AdminCreateUser(RESEND) in the DEV email-sign-in pool requires the
            // email address, not Cognito's generated internal username. Resolve the
            // exact registry address with AdminGetUser immediately before resending.
            // Email is never an authorization key: the provider's immutable sub
            // and username must match the already-authorized registry identity.
            var user = client.adminGetUser(AdminGetUserRequest.builder()
                    .userPoolId(settings.userPoolId()).username(email).build());
            // Reject changed identities/addresses, disabled users, accepted
            // invitations and anything other than the initial-password state.
            if (!subject.equals(attribute(user.userAttributes(), "sub")) ||
                    !subject.equals(user.username()) ||
                    !email.equalsIgnoreCase(attribute(user.userAttributes(), "email")) ||
                    !Boolean.TRUE.equals(user.enabled()) ||
                    user.userStatus() != UserStatusType.FORCE_CHANGE_PASSWORD)
                throw new Failure(409, "Initial invitation is no longer eligible. Use Cognito account recovery or review the account.");
            // The provider does not offer an atomic subject precondition on RESEND.
            // No alias migration, attribute changes, supplied password or automatic
            // retry; check the returned immutable identity before confirming success.
            var response = client.adminCreateUser(AdminCreateUserRequest.builder()
                    .userPoolId(settings.userPoolId()).username(email)
                    .desiredDeliveryMediums(DeliveryMediumType.EMAIL)
                    .forceAliasCreation(false).messageAction(MessageActionType.RESEND).build());
            var returned = response.user();
            if (returned == null || !subject.equals(returned.username()) ||
                    !subject.equals(attribute(returned.attributes(), "sub")))
                throw uncertain();
        } catch (UserNotFoundException missing) {
            throw new Failure(409, "The Cognito identity is missing. Review the account before retrying.");
        } catch (SdkException failure) {
            throw uncertain();
        }
    }

    private static boolean validSubject(String value) {
        // Cognito's opaque subject need not conform to RFC UUID semantics.
        // The DEV email-as-username provider supplies a non-email immutable username.
        return value != null && value.matches("[a-zA-Z0-9_-]{1,128}");
    }

    private static String attribute(List<AttributeType> attributes, String name) {
        var matches = attributes.stream().filter(a -> name.equals(a.name())).toList();
        return matches.size() == 1 ? matches.getFirst().value() : null;
    }

    private static Failure uncertain() {
        return new Failure(503, "Cognito invitation outcome could not be confirmed. Review the DEV user pool before retrying.");
    }

    @Override public void close() {
        try { client.close(); } finally { closeCredentials.run(); }
    }
}
