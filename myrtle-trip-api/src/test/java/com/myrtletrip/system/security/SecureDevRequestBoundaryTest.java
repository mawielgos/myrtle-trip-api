package com.myrtletrip.system.security;

import com.myrtletrip.system.routing.GroupDatabaseRouter;
import com.myrtletrip.system.routing.GroupRequestScope;
import com.myrtletrip.system.routing.ScopedGroupDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockHttpSession;
import com.jayway.jsonpath.JsonPath;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real HTTP security chain and group selection; only datasource/registry are mocked. */
@SpringJUnitWebConfig(classes = {SecureDevRequestBoundaryTest.Fixture.class,
        CognitoDevSecurity.class, CognitoDevController.class,
        SecureDevUiController.class, SecureDevUiAssets.class, SystemAdministrationController.class, SecureParticipantController.class})
@ActiveProfiles("gem-secure-dev")
@TestPropertySource(properties = {
        "server.address=127.0.0.1", "server.port=8082", "server.forward-headers-strategy=none",
        "spring.datasource.url=jdbc:gem:scope-required", "spring.datasource.username=disabled",
        "spring.datasource.password=disabled", "spring.flyway.enabled=false", "spring.sql.init.mode=never",
        "spring.jpa.hibernate.ddl-auto=none", "spring.jpa.open-in-view=false",
        "spring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access=false",
        "spring.jpa.properties.hibernate.cache.use_second_level_cache=false",
        "spring.jpa.properties.hibernate.cache.use_query_cache=false",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.PostgreSQLDialect",
        "spring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect", "spring.jpa.database=postgresql",
        "gem.mail.mode=capture", "GEM_DEV_UI_MODE=direct",
        "GEM_COGNITO_REGION=us-east-2", "GEM_COGNITO_USER_POOL_ID=us-east-2_DevFixture",
        "GEM_COGNITO_CLIENT_ID=gemdevclient123456", "GEM_COGNITO_CLIENT_SECRET=fixture-secret-never-log-1234",
        "GEM_COGNITO_DOMAIN_PREFIX=gem-dev-123456789012-us-east-2"
})
class SecureDevRequestBoundaryTest {
    @DynamicPropertySource
    static void commonUiPath(DynamicPropertyRegistry registry) {
        registry.add("GEM_UI_DIST", UnifiedOfflineRuntimeTest.BUILD::toString);
    }

    static final UUID GROUP = UUID.fromString("aaaaaaaa-aaaa-4aaa-aaaa-aaaaaaaaaaaa");
    static final String HEADER = GroupRequestScope.GROUP_HEADER;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    static class Fixture {
        @Bean ScopedGroupDataSource scoped() { return mock(ScopedGroupDataSource.class); }
        @Bean GroupRequestScope groupRequestScope(ScopedGroupDataSource scoped) { return new GroupRequestScope(scoped); }
        @Bean RegistryAuthorization authorization(org.springframework.core.env.Environment env) {
            return new RegistryAuthorization((issuer, subject) ->
                    Optional.of(new RegistryAuthorization.Account(true, List.of())), DevMfaPolicy.from(env));
        }
        @Bean SystemAdministrationService systemAdministrationService() { return mock(SystemAdministrationService.class); }
        @Bean com.myrtletrip.system.routing.SecureParticipantReader participantReader() { return mock(com.myrtletrip.system.routing.SecureParticipantReader.class); }
        @Bean Trips fixtureTrips() { return new Trips(); }
    }

    @RestController
    static class Trips {
        @GetMapping("/api/trips") Map<String, String> trips() { return Map.of("result","fixture"); }
        @GetMapping("/api/trips/9/participant-portal") Map<String, String> portal() { return Map.of("result","portal"); }
        @org.springframework.web.bind.annotation.PostMapping("/api/trips/9/participant-portal/publish")
        Map<String,String> publish() { return Map.of("result","published"); }
        @GetMapping({"/api/trips/9/daily-update","/api/trips/9/daily-update/history",
                "/api/trips/9/daily-update/history/{id}"}) Map<String,String> daily() { return Map.of("result","daily"); }
        @org.springframework.web.bind.annotation.PostMapping({"/api/trips/9/daily-update/preview","/api/trips/9/daily-update/send"})
        Map<String,String> dailyMutation() { return Map.of("result","capture"); }
        @GetMapping("/api/players") Map<String, String> players() { return Map.of("result","players"); }
        @org.springframework.web.bind.annotation.PostMapping("/api/trips")
        Map<String, String> create() { return Map.of("result","created"); }
    }

    @Autowired WebApplicationContext context;
    @Autowired ScopedGroupDataSource scoped;
    @Autowired SystemAdministrationService system;
    @Autowired com.myrtletrip.system.routing.SecureParticipantReader reader;
    MockMvc mvc;

    @BeforeEach void setup() throws Exception {
        reset(scoped,system,reader);
        when(scoped.inGroup(any(), any(), any())).thenAnswer(call ->
                ((ScopedGroupDataSource.ScopedWork<?>)call.getArgument(2)).execute());
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .defaultRequest(get("/").header("Host", "localhost:8082").with(request -> {
                    request.setServerName("localhost");
                    request.setServerPort(8082);
                    return request;
                }))
                .apply(springSecurity()).build();
    }

    static OAuth2AuthenticationToken login(boolean mfa, boolean expired, String registration) {
        Instant now = Instant.now();
        var claims = mfa ? CognitoMfaTest.verifiedClaims(now.minusSeconds(60)) : CognitoIdentityTest.claims();
        var token = new OidcIdToken("fixture-token", now.minusSeconds(120),
                expired ? now.minusSeconds(1) : now.plusSeconds(600), claims);
        var user = new DefaultOidcUser(List.of(new SimpleGrantedAuthority("OIDC_USER")), token, "sub");
        return new OAuth2AuthenticationToken(user, user.getAuthorities(), registration);
    }

    @Test void anonymousCannotRouteEvenWithGroupHeader() throws Exception {
        mvc.perform(get("/api/trips").header(HEADER, GROUP)).andExpect(status().isUnauthorized());
        verifyNoInteractions(scoped);
    }

    @Test void missingOrDuplicateGroupIsRejectedBeforeRouting() throws Exception {
        var auth = authentication(login(true,false,"cognito"));
        mvc.perform(get("/api/trips").with(auth)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/trips").with(auth).header(HEADER,GROUP.toString(),GROUP.toString()))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(scoped);
    }

    @Test void requestScopeReceivesVerifiedIdentityAndMfaEvidence() throws Exception {
        mvc.perform(get("/api/trips").header(HEADER,GROUP.toString())
                .with(authentication(login(true,false,"cognito"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result").value("fixture"));
        verify(scoped).inGroup(argThat(identity -> identity.systemAdminMfaVerified()
                && identity.issuer().equals(CognitoDevSettingsTest.settings().issuer())
                && identity.subject().equals("fixture-subject")),eq(GROUP),any());
    }

    @Test void mfaIsNotInferredFromHeadersOrGroupSelection() throws Exception {
        mvc.perform(get("/api/trips").header(HEADER,GROUP.toString()).header("X-MFA-Verified","true")
                .with(authentication(login(false,false,"cognito")))).andExpect(status().isOk());
        verify(scoped).inGroup(argThat(identity -> !identity.systemAdminMfaVerified()),eq(GROUP),any());
        // Real registry enforcement was verified in 3C-1; this fixture only verifies the evidence passed in.
    }

    @Test void staleTokenOrWrongProviderNeverRoutes() throws Exception {
        mvc.perform(get("/api/trips").header(HEADER,GROUP.toString())
                .with(authentication(login(true,true,"cognito")))).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/trips").header(HEADER,GROUP.toString())
                .with(authentication(login(true,false,"other")))).andExpect(status().isUnauthorized());
        verifyNoInteractions(scoped);
    }

    @Test void registryDenialCannotFallBackToDefaultDatasource() throws Exception {
    	doThrow(new GroupDatabaseRouter.AccessDenied())
        .when(scoped).inGroup(any(), any(), any());
        mvc.perform(get("/api/trips").header(HEADER,GROUP.toString())
                .with(authentication(login(true,false,"cognito")))).andExpect(status().isForbidden());
    }

    @Test void communicationsParticipantRegistryUnknownAndLegacyRoutesAreDenied() throws Exception {
        var auth = authentication(login(true,false,"cognito"));
        for (String path : List.of("/api/trips/9/daily-update/unknown","/api/participant/event/unknown","/api/system/groups","/api/e2e/identity","/api/trips/unknown")) {
            mvc.perform(get(path).with(auth).header(HEADER,GROUP.toString())).andExpect(status().isForbidden());
        }
        mvc.perform(post("/api/ghin/initialize").with(auth).with(csrf()).header(HEADER,GROUP.toString()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(scoped);
    }

    @Test void publicReadIsSeparateFromAuthenticatedPublisher() throws Exception {
        String token = "A".repeat(43);
        String group = "X-GEM-Participant-Group";
        var event = new com.myrtletrip.participant.ParticipantPortalService.PublishedEvent(
                "Fixture", null, null, Instant.now(), List.of(), null);
        when(reader.read("myrtle-beach", token)).thenReturn(Optional.of(event));
        mvc.perform(get("/api/participant/event").header(group,"myrtle-beach").header("X-Event-Access-Token",token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.eventName").value("Fixture"))
                .andExpect(header().string("Cache-Control","no-store"));
        mvc.perform(get("/api/participant/event").header("X-Event-Access-Token",token))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/participant/event").header(group,"myrtle-beach","other").header("X-Event-Access-Token",token))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/participant/event").header(group,"myrtle-beach").header("X-Event-Access-Token",token).header(HEADER,GROUP))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/participant/event").header(group,"myrtle-beach").header("X-Event-Access-Token",token).header("Origin","https://example.org"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/participant/event").with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/trips/9/participant-portal").header(HEADER,GROUP)).andExpect(status().isUnauthorized());
        verify(reader).read("myrtle-beach", token);
        verifyNoMoreInteractions(reader);
        verifyNoInteractions(scoped);
    }

    @Test void publishingRequiresScopedAdminAndCsrf() throws Exception {
        var auth=authentication(login(true,false,"cognito"));
        mvc.perform(get("/api/trips/9/participant-portal").header(HEADER,GROUP).with(auth))
                .andExpect(status().isOk());
        mvc.perform(post("/api/trips/9/participant-portal/publish").header(HEADER,GROUP).with(auth))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/trips/9/participant-portal/publish").header(HEADER,GROUP).with(auth).with(csrf()))
                .andExpect(status().isOk());
        verify(scoped,times(2)).inGroup(any(),eq(GROUP),any());
        verifyNoInteractions(reader);
    }

    @Test void dailyUpdateIsScopedAndRequiresCsrfForCapture() throws Exception {
        var auth = authentication(login(true,false,"cognito"));
        String base="/api/trips/9/daily-update";
        mvc.perform(get(base)).andExpect(status().isUnauthorized());
        mvc.perform(get(base).with(auth)).andExpect(status().isBadRequest());
        mvc.perform(post(base+"/send").with(auth).header(HEADER,GROUP)).andExpect(status().isForbidden());
        mvc.perform(get(base+"/history/not-a-uuid").with(auth).header(HEADER,GROUP)).andExpect(status().isForbidden());
        verifyNoInteractions(scoped);
        mvc.perform(get(base).with(auth).header(HEADER,GROUP)).andExpect(status().isOk());
        mvc.perform(get(base+"/history").with(auth).header(HEADER,GROUP)).andExpect(status().isOk());
        mvc.perform(get(base+"/history/aaaaaaaa-aaaa-4aaa-aaaa-aaaaaaaaaaaa").with(auth).header(HEADER,GROUP)).andExpect(status().isOk());
        mvc.perform(post(base+"/preview").with(auth).with(csrf().asHeader()).header(HEADER,GROUP)).andExpect(status().isOk());
        mvc.perform(post(base+"/send").with(auth).with(csrf().asHeader()).header(HEADER,GROUP)).andExpect(status().isOk());
        verify(scoped,times(5)).inGroup(any(),eq(GROUP),any());
    }

    @Test void crossOriginAdministrativeRequestNeverOpensScope() throws Exception {
        mvc.perform(get("/api/players").header(HEADER,GROUP.toString())
                .header("Origin","http://localhost:5173")
                .with(authentication(login(true,false,"cognito")))).andExpect(status().isForbidden());
        verifyNoInteractions(scoped);
    }

    @Test void masterDataReadUsesSameGroupBoundary() throws Exception {
        mvc.perform(get("/api/players").header(HEADER,GROUP.toString())
                .with(authentication(login(true,false,"cognito"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result").value("players"));
        verify(scoped).inGroup(any(),eq(GROUP),any());
    }

    @Test void mutationRequiresAuthenticationGroupAndRealCsrfHeader() throws Exception {
        var auth = authentication(login(true,false,"cognito"));
        var session = new MockHttpSession();
        var response = mvc.perform(get("/api/auth/csrf").session(session).with(auth))
                .andExpect(status().isOk()).andReturn().getResponse();
        String token = JsonPath.read(response.getContentAsString(), "$.token");
        String header = JsonPath.read(response.getContentAsString(), "$.headerName");
        mvc.perform(post("/api/trips").session(session).with(auth).header(HEADER,GROUP.toString()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/trips").session(session).with(auth).header(header,"invalid").header(HEADER,GROUP.toString()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/trips").session(session).with(auth).header(header,token))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(scoped);
        mvc.perform(post("/api/trips").session(session).with(auth).header(header,token).header(HEADER,GROUP.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result").value("created"));
        verify(scoped).inGroup(any(),eq(GROUP),any());
    }

    @Test void sessionAndPermissionsDoNotOpenGroupScope() throws Exception {
        var auth = authentication(login(true,false,"cognito"));
        mvc.perform(get("/api/auth/session").with(auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.mfaEvidence").value("VERIFIED"));
        mvc.perform(get("/api/auth/permissions").with(auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.systemAdministrator").value(true))
                .andExpect(jsonPath("$.authorizedGroups").isEmpty());
        verifyNoInteractions(scoped);
    }

    @Test void invitationAcceptanceRequiresAuthorizedIdentityAndRunsOncePerSession() throws Exception {
        var session = new MockHttpSession();
        mvc.perform(get("/api/auth/permissions")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/permissions").with(authentication(login(true,true,"cognito"))))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/permissions").with(authentication(login(false,false,"cognito"))))
                .andExpect(status().isForbidden());
        verifyNoInteractions(system);
        var auth = login(true,false,"cognito");
        var principal = (org.springframework.security.oauth2.core.oidc.user.OidcUser)auth.getPrincipal();
        var expected = CognitoIdentity.from(principal.getIdToken(), CognitoDevSettingsTest.settings(), Instant.now());
        mvc.perform(get("/api/auth/permissions").session(session).with(authentication(auth))).andExpect(status().isOk());
        mvc.perform(get("/api/auth/permissions").session(session).with(authentication(auth))).andExpect(status().isOk());
        verify(system,times(1)).recordInvitationAcceptance(expected);
        verifyNoInteractions(scoped);
    }

    @Test void invitationAuditFailureDoesNotDenyAuthorizedAccessAndCanRetry() throws Exception {
        var session = new MockHttpSession();
        var auth = login(true,false,"cognito");
        doThrow(new SystemAdministrationService.Failure(503,"Registry writer unavailable"))
                .doNothing().when(system).recordInvitationAcceptance(any());
        mvc.perform(get("/api/auth/permissions").session(session).with(authentication(auth))).andExpect(status().isOk());
        mvc.perform(get("/api/auth/permissions").session(session).with(authentication(auth))).andExpect(status().isOk());
        mvc.perform(get("/api/auth/permissions").session(session).with(authentication(auth))).andExpect(status().isOk());
        verify(system,times(2)).recordInvitationAcceptance(any());
        verifyNoInteractions(scoped);
    }

    @Test void publicSecureShellDoesNotOpenGroupScope() throws Exception {
        mvc.perform(get("/api/runtime").param("mode","offline")).andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("secure"))
                .andExpect(header().string("Cache-Control","no-store"));
        mvc.perform(get("/secure/?group=myrtle-beach"))
                .andExpect(status().isFound()).andExpect(redirectedUrl("/?group=myrtle-beach"));
        mvc.perform(get("/trips")).andExpect(status().isUnauthorized());
        mvc.perform(get("/participant")).andExpect(status().isOk());
        mvc.perform(get("/secure")).andExpect(status().isFound())
                .andExpect(redirectedUrl("/"));
        mvc.perform(get("/")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/html"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Common UI fixture")));
        mvc.perform(get("/assets/fixture.js")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("fixture")));
        mvc.perform(get("/assets/not-installed-test-file.js")).andExpect(status().isNotFound());
        mvc.perform(get("/secure/private/anything")).andExpect(status().isUnauthorized());
        mvc.perform(post("/").with(authentication(login(true,false,"cognito"))).with(csrf()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(scoped);
    }

    @Test void invalidOidcCallbackReturnsToSecureSignInWithoutGroupScope() throws Exception {
        mvc.perform(get("/login/oauth2/code/cognito").param("code","fake").param("state","invalid"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/?login=failed"));
        verifyNoInteractions(scoped);
    }

    @Test void csrfEndpointRequiresVerifiedSessionAndNoGroupScope() throws Exception {
        mvc.perform(get("/api/auth/csrf")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/csrf").with(authentication(login(true,true,"cognito"))))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/csrf").with(authentication(login(true,false,"cognito"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.parameterName").value("_csrf"))
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(header().string("Cache-Control", "no-store"));
        verifyNoInteractions(scoped);
    }

    @Test void realCsrfTokenSupportsNativePostLogoutAndCognitoReturn() throws Exception {
        var auth = authentication(login(true,false,"cognito"));
        var session = new MockHttpSession();
        var response = mvc.perform(get("/api/auth/csrf").session(session).with(auth))
                .andExpect(status().isOk()).andReturn().getResponse();
        String token = JsonPath.read(response.getContentAsString(), "$.token");
        mvc.perform(post("/logout").session(session).with(auth))
                .andExpect(status().isForbidden());
        mvc.perform(post("/logout").session(session).with(auth).param("_csrf",token))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(CognitoDevSettingsTest.settings().logoutUrl()));
        org.junit.jupiter.api.Assertions.assertTrue(session.isInvalid());
        mvc.perform(get("/signed-out")).andExpect(status().isSeeOther())
                .andExpect(redirectedUrl("/"));
        mvc.perform(get("/api/trips").header(HEADER,GROUP.toString())).andExpect(status().isUnauthorized());
        verifyNoInteractions(scoped);
    }

    @Test void systemOverviewRequiresVerifiedMfaAndNeverOpensGroupScope() throws Exception {
        mvc.perform(get("/api/system/overview")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/system/overview").with(authentication(login(false,false,"cognito"))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/system/overview").with(authentication(login(true,true,"cognito"))))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(system,scoped);
        var overview = new SystemAdministrationService.Overview(GROUP,List.of(),List.of(),List.of(),List.of());
        when(system.overview(any())).thenReturn(overview);
        var auth = authentication(login(true,false,"cognito"));
        mvc.perform(get("/api/system/overview").with(auth).header(HEADER,GROUP.toString()))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/system/overview").with(auth).header("Origin","http://localhost:5173"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(system,scoped);
        mvc.perform(get("/api/system/overview").with(auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.groups").isEmpty());
        verify(system).overview(argThat(caller -> caller.mfaVerified() &&
                caller.identity().subject().equals("fixture-subject")));
        verifyNoInteractions(scoped);
    }

    @Test void invitationEndpointsRequireMfaCsrfAndUnscopedSession() throws Exception {
        var auth = authentication(login(true,false,"cognito"));
        var withoutMfa = authentication(login(false,false,"cognito"));
        String invite = "/api/system/invitations";
        String resend = "/api/system/users/"+GROUP+"/resend-invitation";
        String body = "{\"displayName\":\"New Commissioner\",\"email\":\"test@example.invalid\",\"groupIds\":[\""+GROUP+"\"]}";
        for (String path : List.of(invite,resend)) {
            mvc.perform(post(path).with(csrf().asHeader()).contentType("application/json").content(body)).andExpect(status().isUnauthorized());
            mvc.perform(post(path).with(auth).contentType("application/json").content(body)).andExpect(status().isForbidden());
            mvc.perform(post(path).with(withoutMfa).with(csrf().asHeader()).contentType("application/json").content(body)).andExpect(status().isForbidden());
            mvc.perform(post(path).with(auth).with(csrf().asHeader()).header(HEADER,GROUP).contentType("application/json").content(body)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(system,scoped);
        when(system.inviteCommissioner(any(),any())).thenReturn(new SystemAdministrationService.Result("Invited"));
        when(system.resendInvitation(any(),eq(GROUP))).thenReturn(new SystemAdministrationService.Result("Sent"));
        mvc.perform(post(invite).with(auth).with(csrf().asHeader()).contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));
        mvc.perform(post(resend).with(auth).with(csrf().asHeader())).andExpect(status().isOk());
        verify(system).inviteCommissioner(any(),eq(new SystemAdministrationService.InviteCommissioner("New Commissioner","test@example.invalid",List.of(GROUP))));
        verify(system).resendInvitation(any(),eq(GROUP));
        verifyNoInteractions(scoped);
    }

    @Test void systemMutationRequiresCsrfAndDoesNotAcceptAGroupHeader() throws Exception {
        var auth = authentication(login(true,false,"cognito"));
        String body = "{\"slug\":\"new-group\",\"displayName\":\"New group\"}";
        mvc.perform(post("/api/system/groups").with(auth).contentType("application/json").content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/system/groups").with(auth).with(csrf().asHeader()).header(HEADER,GROUP.toString())
                .contentType("application/json").content(body)).andExpect(status().isBadRequest());
        verifyNoInteractions(system,scoped);
        when(system.createGroup(any(),any())).thenReturn(new SystemAdministrationService.Result("Created"));
        mvc.perform(post("/api/system/groups").with(auth).with(csrf().asHeader()).contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.message").value("Created"));
        verify(system).createGroup(any(),eq(new SystemAdministrationService.CreateGroup("new-group","New group")));
        verifyNoInteractions(scoped);
    }

    @Test void invitationAccessRequestUsesAuthenticatedIdentityWithoutGrantingRole() throws Exception {
        when(system.requestAccess(any(),any())).thenReturn(new SystemAdministrationService.Result("Pending"));
        mvc.perform(post("/api/system/access-request").with(authentication(login(false,false,"cognito")))
                .with(csrf().asHeader()).contentType("application/json").content("{\"displayName\":\"New golfer\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.message").value("Pending"));
        verify(system).requestAccess(argThat(caller -> !caller.mfaVerified() &&
                caller.identity().subject().equals("fixture-subject")),eq(new SystemAdministrationService.RequestAccess("New golfer")));
        verifyNoInteractions(scoped);
    }
}
