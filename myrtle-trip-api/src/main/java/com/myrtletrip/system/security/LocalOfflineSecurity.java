package com.myrtletrip.system.security;

import com.myrtletrip.system.routing.GroupRequestScope;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.Customizer;
import org.springframework.security.web.SecurityFilterChain;

/** Explicit offline/e2e legacy behavior, only under the local runtime guard. */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@Profile({"gem-offline-dev", "e2e"})
class LocalOfflineSecurity {
    @Bean
    SecurityFilterChain offlineChain(HttpSecurity http, Environment env) throws Exception {
        RuntimeModeGuard.requireSafe(env);
        return http
                .authorizeHttpRequests(auth -> auth
                        // A former secure document may still be open after a local
                        // restart on the shared port. Never reinterpret its scoped
                        // request as an offline operation on the ordinary datasource.
                        .requestMatchers(request -> request.getHeader(GroupRequestScope.GROUP_HEADER) != null
                                || request.getHeader("X-CSRF-TOKEN") != null
                                || request.getHeader(com.myrtletrip.system.routing.SecureParticipantReader.GROUP_HEADER) != null).denyAll()
                        .requestMatchers("/api/auth/**", "/api/system/**", "/oauth2/**",
                                "/login/**", "/logout", "/signed-out", "/auth-error").denyAll()
                        .anyRequest().permitAll())
                .cors(Customizer.withDefaults())
                .csrf(csrf -> csrf.disable())
                .logout(logout -> logout.disable())
                .requestCache(cache -> cache.disable())
                .formLogin(login -> login.disable())
                .httpBasic(basic -> basic.disable())
                .build();
    }
}
