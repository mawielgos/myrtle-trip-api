package com.myrtletrip.system.security;

import com.myrtletrip.system.routing.GroupRequestScope;
import com.myrtletrip.system.routing.ScopedGroupDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.mock.web.MockHttpSession;
import com.jayway.jsonpath.JsonPath;

import java.time.Instant;
import java.util.List;

import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitWebConfig(classes = {SecureDevRequestBoundaryTest.Fixture.class,
        CognitoDevSecurity.class, CognitoDevController.class, SecureDevUiController.class,
        SecureDevUiAssets.class, SystemAdministrationController.class})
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
        "gem.mail.mode=capture", "GEM_DEV_UI_MODE=vite",
        "GEM_COGNITO_REGION=us-east-2", "GEM_COGNITO_USER_POOL_ID=us-east-2_DevFixture",
        "GEM_COGNITO_CLIENT_ID=gemdevclient123456", "GEM_COGNITO_CLIENT_SECRET=fixture-secret-never-log-1234",
        "GEM_COGNITO_DOMAIN_PREFIX=gem-dev-123456789012-us-east-2"
})
class SecureViteRequestBoundaryTest {
    private static final String HEADER = GroupRequestScope.GROUP_HEADER;
    private static final String GROUP = SecureDevRequestBoundaryTest.GROUP.toString();
    private static final String VITE = "http://localhost:5173";
    @Autowired WebApplicationContext context;
    @Autowired ScopedGroupDataSource scoped;
    @Autowired SystemAdministrationService system;
    MockMvc mvc;

    @BeforeEach void setup() throws Exception {
        reset(scoped, system);
        when(scoped.inGroup(any(), any(), any())).thenAnswer(call ->
                ((ScopedGroupDataSource.ScopedWork<?>)call.getArgument(2)).execute());
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private static MockHttpServletRequestBuilder at(MockHttpServletRequestBuilder request, int port) {
        return request.header("Host", "localhost:" + port).with(r -> {
            r.setServerName("localhost");
            r.setServerPort(port);
            return r;
        });
    }

    private static OAuth2AuthenticationToken login() {
        Instant now = Instant.now();
        var token = new OidcIdToken("fixture-token", now.minusSeconds(120),
                now.plusSeconds(600), CognitoMfaTest.verifiedClaims(now.minusSeconds(60)));
        var user = new DefaultOidcUser(List.of(new SimpleGrantedAuthority("OIDC_USER")), token, "sub");
        return new OAuth2AuthenticationToken(user, user.getAuthorities(), "cognito");
    }

    @Test void viteProxyKeepsOriginalHostAndOriginWithNoGroupFallback() throws Exception {
        mvc.perform(at(get("/api/runtime"),5173)).andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("secure"));
        mvc.perform(at(get("/api/trips"),5173).header(HEADER,GROUP)).andExpect(status().isUnauthorized());
        mvc.perform(at(get("/api/trips"),5173).with(authentication(login())))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(scoped);
        mvc.perform(at(get("/api/trips"),5173).header(HEADER,GROUP).header("Origin",VITE)
                .with(authentication(login()))).andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("fixture"));
        verify(scoped).inGroup(any(),eq(SecureDevRequestBoundaryTest.GROUP),any());
    }

    @Test void crossOriginDirectAndForwardedHostCannotRouteOrExposeSession() throws Exception {
        var auth = authentication(login());
        mvc.perform(at(get("/api/trips"),8082).header("Origin",VITE).header(HEADER,GROUP)
                .header("X-Forwarded-Host","localhost:5173").with(auth)).andExpect(status().isForbidden());
        mvc.perform(at(get("/api/trips"),5173).header("Origin","http://localhost:9999")
                .header(HEADER,GROUP).with(auth)).andExpect(status().isForbidden());
        mvc.perform(at(get("/api/auth/session"),8082).with(auth)).andExpect(status().isForbidden());
        mvc.perform(at(get("/api/auth/csrf"),5173).header("Origin","https://untrusted.example").with(auth))
                .andExpect(status().isForbidden());
        mvc.perform(at(get("/api/system/overview"),5173).header("Origin","http://localhost:8082").with(auth))
                .andExpect(status().isForbidden());
        verifyNoInteractions(scoped,system);
    }

    @Test void csrfAndAuthorizationRemainRequiredThroughVite() throws Exception {
        var auth = authentication(login());
        var session = new MockHttpSession();
        var response = mvc.perform(at(get("/api/auth/csrf"),5173).session(session).with(auth))
                .andExpect(status().isOk()).andReturn().getResponse();
        String token = JsonPath.read(response.getContentAsString(), "$.token");
        mvc.perform(at(post("/api/trips"),5173).session(session).with(auth)
                .header("Origin",VITE).header(HEADER,GROUP)).andExpect(status().isForbidden());
        mvc.perform(at(post("/api/trips"),5173).session(session).with(auth)
                .header("Origin",VITE).header("X-CSRF-TOKEN",token)).andExpect(status().isBadRequest());
        verifyNoInteractions(scoped);
        mvc.perform(at(post("/api/trips"),5173).session(session).with(auth)
                .header("Origin",VITE).header("X-CSRF-TOKEN",token).header(HEADER,GROUP))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result").value("created"));
        verify(scoped).inGroup(any(),eq(SecureDevRequestBoundaryTest.GROUP),any());
    }

    @Test void loginAndLogoutUseTrustedFixedReturnLocations() throws Exception {
        String location = mvc.perform(at(get("/oauth2/authorization/cognito"),5173))
                .andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
        assertNotNull(location);
        assertTrue(location.startsWith(CognitoDevSettingsTest.settings().domain()+"/oauth2/authorize?"));
        // Parse the query to verify the unchanged AWS callback, regardless of URL encoder.
        var query = java.net.URI.create(location).getRawQuery();
        assertTrue(java.net.URLDecoder.decode(query,java.nio.charset.StandardCharsets.UTF_8)
                .contains("redirect_uri="+CognitoDevSettings.CALLBACK));
        mvc.perform(at(get("/login/oauth2/code/cognito"),8082).param("code","fake").param("state","invalid"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl(VITE+"/?login=failed"));
        mvc.perform(at(get("/signed-out"),8082).param("returnTo","https://untrusted.example"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl(VITE+"/"));
        mvc.perform(at(get("/"),8082)).andExpect(status().isSeeOther()).andExpect(redirectedUrl(VITE+"/"));
        var auth = authentication(login());
        var session = new MockHttpSession();
        var csrf = mvc.perform(at(get("/api/auth/csrf"),5173).session(session).with(auth))
                .andExpect(status().isOk()).andReturn().getResponse();
        String token = JsonPath.read(csrf.getContentAsString(), "$.token");
        mvc.perform(at(post("/logout"),5173).session(session).with(auth).header("Origin","http://localhost:9999")
                .param("_csrf",token)).andExpect(status().isForbidden());
        assertFalse(session.isInvalid());
        mvc.perform(at(post("/logout"),5173).session(session).with(auth).header("Origin",VITE)
                .param("_csrf",token)).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(CognitoDevSettingsTest.settings().logoutUrl()));
        assertTrue(session.isInvalid());
        verifyNoInteractions(scoped);
    }
}
