package com.myrtletrip.authdev;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import static org.mockito.Mockito.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * No AWS calls. Spring Security test principals are injected ONLY in this test
 * source. Real signed Cognito tokens and interactive login are verified locally.
 */
@SpringBootTest(properties = {
        "GEM_COGNITO_REGION=us-east-2",
        "GEM_COGNITO_USER_POOL_ID=us-east-2_DevFixture",
        "GEM_COGNITO_CLIENT_ID=gemdevclient123456",
        "GEM_COGNITO_CLIENT_SECRET=fixture-secret-never-log-1234",
        "GEM_COGNITO_DOMAIN_PREFIX=gem-dev-123456789012-us-east-2"
})
class CognitoDevSecurityTest {
    @Autowired WebApplicationContext context;
    @MockitoBean RegistryAuthorization.Lookup registryLookup;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void harnessHasNoDefaultDatasourceOrGemServices() {
        assertFalse(context.containsBean("dataSource"));
        assertFalse(context.containsBean("entityManagerFactory"));
        assertFalse(context.containsBean("flyway"));
        assertFalse(context.containsBean("tripRepository"));
    }

    @Test
    void publicHomeHasSignInLinkAndCsrfLogoutForm() throws Exception {
        mvc.perform(get("/")).andExpect(status().isOk())
                .andExpect(content().string(containsString("/oauth2/authorization/cognito")))
                .andExpect(content().string(containsString("name=\"_csrf\"")));
    }

    @Test
    void anonymousSessionRejected() throws Exception {
        mvc.perform(get("/api/auth/session")).andExpect(status().isUnauthorized());
    }

    @Test
    void loginRedirectUsesExactCodeFlowStateNonceAndPkceWithoutSecret() throws Exception {
        var response = mvc.perform(get("/oauth2/authorization/cognito"))
                .andExpect(status().is3xxRedirection()).andReturn().getResponse();
        var location = URI.create(response.getHeader("Location"));
        assertEquals("gem-dev-123456789012-us-east-2.auth.us-east-2.amazoncognito.com", location.getHost());
        assertEquals("/oauth2/authorize", location.getPath());
        String query = URLDecoder.decode(location.getRawQuery(), StandardCharsets.UTF_8);
        assertTrue(query.contains("response_type=code"));
        assertTrue(query.contains("client_id=gemdevclient123456"));
        assertTrue(query.contains("redirect_uri=http://localhost:8082/login/oauth2/code/cognito"));
        assertTrue(query.contains("state="));
        assertTrue(query.contains("nonce="));
        assertTrue(query.contains("code_challenge="));
        assertTrue(query.contains("code_challenge_method=S256"));
        assertTrue(query.contains("prompt=login"));
        assertFalse(query.contains(CognitoDevSettingsTest.SECRET));
        assertFalse(query.contains("client_secret"));
    }

    @Test
    void invalidCallbackWithoutSavedStateFailsClosed() throws Exception {
        mvc.perform(get("/login/oauth2/code/cognito").param("code","fake").param("state","invalid"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/auth-error"));
        mvc.perform(get("/api/auth/session")).andExpect(status().isUnauthorized());
    }

    @Test
    void callbackWithSavedAuthorizationButWrongStateIsRejectedBeforeTokenExchange() throws Exception {
        var redirect = mvc.perform(get("/oauth2/authorization/cognito"))
                .andExpect(status().is3xxRedirection()).andReturn();
        var session = (MockHttpSession) redirect.getRequest().getSession(false);
        assertNotNull(session);
        mvc.perform(get("/login/oauth2/code/cognito").session(session)
                        .param("code", "fake-code").param("state", "wrong-state"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/auth-error"));
        mvc.perform(get("/api/auth/session").session(session))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void authenticatedIdentityIsNotGemAuthorizationAndNoTokensReturned() throws Exception {
        mvc.perform(get("/api/auth/session").with(oidcLogin().oidcUser(fixtureUser(false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticated").value(true))
                .andExpect(jsonPath("$.gemGroupAccess").value(false))
                .andExpect(jsonPath("$.mfaEvidence").value("MISSING"))
                .andExpect(jsonPath("$.issuer").value(CognitoDevSettingsTest.settings().issuer()))
                .andExpect(jsonPath("$.subject").value("fixture-subject"))
                .andExpect(jsonPath("$.verifiedEmail").value("fixture@example.invalid"))
                .andExpect(content().string(not(containsString("fixture-id-token"))))
                .andExpect(content().string(not(containsString(CognitoDevSettingsTest.SECRET))));
    }

    @Test
    void expiredIdTokenSessionRejected() throws Exception {
        mvc.perform(get("/api/auth/session").with(oidcLogin().oidcUser(fixtureUser(true))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void noExistingGemEndpointsEvenForAuthenticatedIdentity() throws Exception {
        for (String path : List.of("/api/trips", "/api/courses", "/api/players", "/api/participant/event",
                "/api/system/groups")) {
            mvc.perform(get(path).with(oidcLogin().oidcUser(fixtureUser(false))))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(post("/api/auth/session").with(oidcLogin().oidcUser(fixtureUser(false))).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void logoutRequiresCsrfAndRedirectsOnlyToConfiguredCognitoDomain() throws Exception {
        mvc.perform(post("/logout").with(oidcLogin().oidcUser(fixtureUser(false))))
                .andExpect(status().isForbidden());
        var session = new MockHttpSession();
        mvc.perform(post("/logout").session(session)
                        .param("logout_uri","https://not-the-configured-site.invalid/")
                        .with(oidcLogin().oidcUser(fixtureUser(false))).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(CognitoDevSettingsTest.settings().logoutUrl()));
        assertTrue(session.isInvalid());
        mvc.perform(get("/api/auth/session")).andExpect(status().isUnauthorized());
    }

    @Test
    void anonymousPermissionsDeniedBeforeLookup() throws Exception {
        mvc.perform(get("/api/auth/permissions")).andExpect(status().isUnauthorized());
        verifyNoInteractions(registryLookup);
    }

    @Test
    void signedMfaProofReportedWithoutRegistryLookup() throws Exception {
        mvc.perform(get("/api/auth/session").with(oidcLogin().oidcUser(mfaUser())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mfaEvidence").value("VERIFIED"))
                .andExpect(jsonPath("$.gemGroupAccess").value(false));
        verifyNoInteractions(registryLookup);
    }

    @Test
    void registeredSystemAdminWithVerifiedMfaMaySeeOwnPermissionsOnly() throws Exception {
        when(registryLookup.find(CognitoDevSettingsTest.settings().issuer(), "fixture-subject"))
                .thenReturn(Optional.of(new RegistryAuthorization.Account(true, List.of())));
        mvc.perform(get("/api/auth/permissions").with(oidcLogin().oidcUser(mfaUser())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authorized").value(true))
                .andExpect(jsonPath("$.systemAdministrator").value(true))
                .andExpect(jsonPath("$.gemGroupAccess").value(false))
                .andExpect(jsonPath("$.authorizedGroups").isEmpty());
        mvc.perform(get("/api/trips").with(oidcLogin().oidcUser(mfaUser())))
                .andExpect(status().isForbidden());
    }

    @Test
    void passwordOnlyAdminDeniedEvenIfAssignedCommissioner() throws Exception {
        var option = new RegistryAuthorization.GroupOption(UUID.randomUUID(), "a", "A", true);
        when(registryLookup.find(CognitoDevSettingsTest.settings().issuer(), "fixture-subject"))
                .thenReturn(Optional.of(new RegistryAuthorization.Account(true, List.of(option))));
        mvc.perform(get("/api/auth/permissions").with(oidcLogin().oidcUser(fixtureUser(false))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.authorized").value(false));
    }

    @Test
    void unknownUserCannotUseQueryParametersToEscalate() throws Exception {
        when(registryLookup.find(CognitoDevSettingsTest.settings().issuer(), "fixture-subject"))
                .thenReturn(Optional.empty());
        mvc.perform(get("/api/auth/permissions").param("systemAdmin", "true")
                        .param("subject", "some-admin").with(oidcLogin().oidcUser(mfaUser())))
                .andExpect(status().isForbidden());
        verify(registryLookup).find(CognitoDevSettingsTest.settings().issuer(), "fixture-subject");
    }

    @Test
    void commissionerWithoutMfaGetsOnlyAssignedGroups() throws Exception {
        var option = new RegistryAuthorization.GroupOption(UUID.randomUUID(), "a", "A", true);
        when(registryLookup.find(CognitoDevSettingsTest.settings().issuer(), "fixture-subject"))
                .thenReturn(Optional.of(new RegistryAuthorization.Account(false, List.of(option))));
        mvc.perform(get("/api/auth/permissions").with(oidcLogin().oidcUser(fixtureUser(false))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.systemAdministrator").value(false))
                .andExpect(jsonPath("$.authorizedGroups[0].slug").value("a"))
                .andExpect(jsonPath("$.authorizedGroups[0].commissioner").value(true));
    }

    @Test
    void registryFailureReturnsGenericUnavailable() throws Exception {
        when(registryLookup.find(CognitoDevSettingsTest.settings().issuer(), "fixture-subject"))
                .thenThrow(new SQLException("private-db-error"));
        mvc.perform(get("/api/auth/permissions").with(oidcLogin().oidcUser(mfaUser())))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().string(not(containsString("private-db-error"))));
    }

    @Test
    void expiredIdentityCannotReachRegistry() throws Exception {
        mvc.perform(get("/api/auth/permissions").with(oidcLogin().oidcUser(fixtureUser(true))))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(registryLookup);
    }

    private static DefaultOidcUser mfaUser() {
        Instant now = Instant.now();
        var token = new OidcIdToken("fixture-mfa-id-token", now.minusSeconds(60),
                now.plusSeconds(600), CognitoMfaTest.verifiedClaims(now.minusSeconds(60)));
        return new DefaultOidcUser(List.of(new SimpleGrantedAuthority("OIDC_USER")), token, "sub");
    }

    private static DefaultOidcUser fixtureUser(boolean expired) {
        Instant now = Instant.now();
        var token = new OidcIdToken("fixture-id-token", now.minusSeconds(60),
                expired ? now.minusSeconds(1) : now.plusSeconds(600), CognitoIdentityTest.claims());
        return new DefaultOidcUser(List.of(new SimpleGrantedAuthority("OIDC_USER")), token, "sub");
    }
}
