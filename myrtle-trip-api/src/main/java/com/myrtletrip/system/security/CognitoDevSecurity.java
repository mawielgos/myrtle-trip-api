package com.myrtletrip.system.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.util.matcher.RequestMatcher;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import com.myrtletrip.system.routing.GroupDatabaseRouter;
import com.myrtletrip.system.routing.GroupRequestScope;
import com.myrtletrip.system.routing.GroupRequestScopeFilter;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

import java.time.Instant;
import java.util.List;

@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@Profile("gem-secure-dev")
class CognitoDevSecurity {
    @Bean
    CognitoDevSettings settings(Environment env) {
        return CognitoDevSettings.from(env);
    }

    @Bean
    ClientRegistrationRepository registrations(CognitoDevSettings settings) {
        // Explicit known Cognito endpoints and fixed localhost callback.
        // Spring Security verifies ID token signature, issuer, audience, state and nonce.
        var registration = ClientRegistration.withRegistrationId("cognito")
                .clientId(settings.clientId())
                .clientSecret(settings.clientSecret())
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri(CognitoDevSettings.CALLBACK)
                .scope("openid", "email")
                .issuerUri(settings.issuer())
                .authorizationUri(settings.domain() + "/oauth2/authorize")
                .tokenUri(settings.domain() + "/oauth2/token")
                .jwkSetUri(settings.issuer() + "/.well-known/jwks.json")
                .userInfoUri(settings.domain() + "/oauth2/userInfo")
                .userNameAttributeName("sub")
                .clientName("GEM DEV Cognito")
                .clientSettings(ClientRegistration.ClientSettings.builder().requireProofKey(true).build())
                .build();
        return new InMemoryClientRegistrationRepository(registration);
    }

    @Bean
    HttpSessionOAuth2AuthorizedClientRepository authorizedClients() {
        // Provider tokens remain in the server-side session, never localStorage
        // or a browser-facing response. Session invalidation discards them.
        return new HttpSessionOAuth2AuthorizedClientRepository();
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http, CognitoDevSettings settings,
                                 HttpSessionOAuth2AuthorizedClientRepository authorizedClients,
                                 ClientRegistrationRepository registrations, GroupRequestScope scope,
                                 Environment environment) throws Exception {
        RuntimeModeGuard.requireSafe(environment);
        LocalDevUi ui = LocalDevUi.from(environment);
        // This exact matcher is shared by the authorization rules and scope filter.
        RequestMatcher groupRoute = GroupAdministrativeRoutes::matches;
        RequestMatcher systemRoute = SystemAdministrativeRoutes::matches;
        var groupFilter = new GroupRequestScopeFilter(scope, () -> currentIdentity(settings));
        Filter routed = (request, response, chain) -> {
            if (request instanceof HttpServletRequest httpRequest &&
                    (groupRoute.matches(httpRequest) || systemRoute.matches(httpRequest))) {
                if (systemRoute.matches(httpRequest)) {
                    var result = (HttpServletResponse) response;
                    result.setHeader("Cache-Control", "no-store");
                    // A control-plane request must be unscoped; cannot inherit a
                    // caller's group header or enter the group datasource.
                    if (httpRequest.getHeader(GroupRequestScope.GROUP_HEADER) != null
                            || httpRequest.getDispatcherType() != jakarta.servlet.DispatcherType.REQUEST) {
                        result.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                        return;
                    }
                    chain.doFilter(request,response);
                } else {
                    groupFilter.doFilter(request, response, chain);
                }
            } else {
                chain.doFilter(request, response);
            }
        };
        // Check the actual browser-facing host and Origin before CSRF,
        // authentication, logout, registry access or group routing. Do not
        // use forwarded headers. Provider callbacks keep the fixed 8082 URI
        // and are independently verified by the OAuth state/nonce/PKCE flow.
        Filter browserBoundary = (request, response, chain) -> {
            if (request instanceof HttpServletRequest httpRequest) {
                String path = httpRequest.getRequestURI();
                boolean protectedBrowserPath = (path.startsWith("/api/") && !"/api/runtime".equals(path))
                        || "/oauth2/authorization/cognito".equals(path) || "/logout".equals(path);
                if (protectedBrowserPath && !ui.allows(httpRequest)) {
                    var denied = (HttpServletResponse) response;
                    denied.setHeader("Cache-Control", "no-store");
                    denied.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    return;
                }
            }
            chain.doFilter(request, response);
        };
        // Require a fresh interactive sign-in, not a silent provider-cookie login.
        var resolver = new DefaultOAuth2AuthorizationRequestResolver(registrations, "/oauth2/authorization");
        resolver.setAuthorizationRequestCustomizer(builder ->
                builder.additionalParameters(parameters -> parameters.put("prompt", "login")));
        http.authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/", "/signed-out", "/auth-error",
                                "/oauth2/authorization/cognito", "/login/oauth2/code/cognito",
                                "/secure", "/secure/", "/participant", "/api/participant/event", "/assets/**", "/gem-icon.ico",
                                "/gem-touch-icon.png", "/favicon.svg", "/icons.svg", "/api/runtime").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/auth/session", "/api/auth/permissions",
                                "/api/auth/csrf").authenticated()
                        .requestMatchers(groupRoute, systemRoute).authenticated()
                        .anyRequest().denyAll())
                .requestCache(cache -> cache.disable())
                .addFilterBefore(browserBoundary, CsrfFilter.class)
                .addFilterAfter(routed, AuthorizationFilter.class)
                .exceptionHandling(ex -> ex.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .oauth2Login(login -> login
                        .loginPage("/")
                        .defaultSuccessUrl(ui.returnToUi(""), true)
                        .failureUrl(ui.returnToUi("?login=failed"))
                        .authorizedClientRepository(authorizedClients)
                        .authorizationEndpoint(endpoint -> endpoint.authorizationRequestResolver(resolver))
                        .userInfoEndpoint(user -> user.oidcUserService(verifyCognitoIdentity(settings))))
                // CSRF remains enabled. Spring provides a POST confirmation on GET /logout.
                .logout(logout -> logout.logoutUrl("/logout")
                        .invalidateHttpSession(true)
                        .clearAuthentication(true)
                        .deleteCookies("GEM_SECURE_DEV_SESSION")
                        .logoutSuccessHandler((request, response, authentication) ->
                                response.sendRedirect(settings.logoutUrl())));
        return http.build();
    }

    static GroupDatabaseRouter.Identity currentIdentity(CognitoDevSettings settings) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof OAuth2AuthenticationToken oauth)
                || !oauth.isAuthenticated()
                || !"cognito".equals(oauth.getAuthorizedClientRegistrationId())
                || !(oauth.getPrincipal() instanceof OidcUser oidc)) {
            return null;
        }
        try {
            Instant now = Instant.now();
            var verified = CognitoIdentity.from(oidc.getIdToken(), settings, now);
            var evidence = CognitoMfa.from(oidc.getIdToken(), now);
            return new GroupDatabaseRouter.Identity(verified.issuer(), verified.subject(),
                    evidence == CognitoMfa.Evidence.VERIFIED);
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    private static OAuth2UserService<OidcUserRequest, OidcUser> verifyCognitoIdentity(CognitoDevSettings settings) {
        return request -> {
            try {
                CognitoIdentity.from(request.getIdToken(), settings, Instant.now());
            } catch (RuntimeException ex) {
                throw new OAuth2AuthenticationException(new OAuth2Error("invalid_id_token"),
                        "Cognito identity verification failed.");
            }
            // No directory/role lookup from claims, no extra UserInfo API fetch.
            return new DefaultOidcUser(List.of(new SimpleGrantedAuthority("OIDC_USER")),
                    request.getIdToken(), "sub");
        };
    }
}
