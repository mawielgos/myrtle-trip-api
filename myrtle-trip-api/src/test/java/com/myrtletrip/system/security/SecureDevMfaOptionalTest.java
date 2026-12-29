package com.myrtletrip.system.security;

import com.myrtletrip.system.routing.ScopedGroupDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import java.util.List;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static com.myrtletrip.system.security.SecureDevRequestBoundaryTest.*;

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
        "gem.mail.mode=capture", "GEM_DEV_UI_MODE=direct", "GEM_DEV_REQUIRE_MFA=false",
        "GEM_COGNITO_REGION=us-east-2", "GEM_COGNITO_USER_POOL_ID=us-east-2_DevFixture",
        "GEM_COGNITO_CLIENT_ID=gemdevclient123456", "GEM_COGNITO_CLIENT_SECRET=fixture-secret-never-log-1234",
        "GEM_COGNITO_DOMAIN_PREFIX=gem-dev-123456789012-us-east-2"
})
class SecureDevMfaOptionalTest {
    @Autowired WebApplicationContext context;
    @Autowired ScopedGroupDataSource scoped;
    @Autowired SystemAdministrationService system;
    MockMvc mvc;

    @BeforeEach void setup() throws Exception {
        reset(scoped,system);
        when(scoped.inGroup(any(), any(), any())).thenAnswer(call ->
                ((ScopedGroupDataSource.ScopedWork<?>)call.getArgument(2)).execute());
        mvc=MockMvcBuilders.webAppContextSetup(context)
                .defaultRequest(get("/").header("Host","localhost:8082").with(request -> {
                    request.setServerName("localhost"); request.setServerPort(8082); return request;
                })).apply(springSecurity()).build();
    }

    @Test void verifiedIdentityWithoutMfaCanEnterLocalAdminButEvidenceStaysMissing() throws Exception {
        var auth=authentication(login(false,false,"cognito"));
        mvc.perform(get("/api/auth/session").with(auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.mfaEvidence").value("MISSING")).andExpect(jsonPath("$.mfaRequired").value(false));
        mvc.perform(get("/api/auth/permissions").with(auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.systemAdministrator").value(true))
                .andExpect(jsonPath("$.mfaEvidence").value("MISSING")).andExpect(jsonPath("$.mfaRequired").value(false));
        when(system.overview(any())).thenReturn(new SystemAdministrationService.Overview(GROUP,List.of(),List.of(),List.of(),List.of()));
        mvc.perform(get("/api/system/overview").with(auth)).andExpect(status().isOk());
        verify(system).overview(argThat(c -> !c.mfaVerified()));
        mvc.perform(get("/api/trips").with(auth).header(HEADER,GROUP)).andExpect(status().isOk());
        verify(scoped).inGroup(argThat(i -> !i.systemAdminMfaVerified()), eq(GROUP),any());
    }

    @Test void optionalMfaNeverOverridesAuthenticationScopeOrCsrf() throws Exception {
        mvc.perform(get("/api/system/overview")).andExpect(status().isUnauthorized());
        var auth=authentication(login(false,false,"cognito"));
        mvc.perform(get("/api/trips").with(auth)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/trips").with(authentication(login(false,true,"cognito"))).header(HEADER,GROUP))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/system/groups").with(auth)).andExpect(status().isForbidden());
        verifyNoInteractions(scoped,system);
    }
}
