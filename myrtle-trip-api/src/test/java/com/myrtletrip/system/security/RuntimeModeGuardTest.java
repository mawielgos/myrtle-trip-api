package com.myrtletrip.system.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.*;

class RuntimeModeGuardTest {
    static MockEnvironment local(String mode, String port, String database) {
        var env = new MockEnvironment()
                .withProperty("server.address", "127.0.0.1")
                .withProperty("server.port", port)
                .withProperty("server.forward-headers-strategy", "none")
                .withProperty("spring.datasource.url", "jdbc:postgresql://localhost:5432/" + database)
                .withProperty("gem.mail.mode", "capture");
        env.setActiveProfiles(mode);
        return env;
    }

    static MockEnvironment secure() {
        return local(RuntimeModeGuard.SECURE, "8082", "unused")
                .withProperty("spring.datasource.url", "jdbc:gem:scope-required")
                .withProperty("spring.datasource.username", "disabled")
                .withProperty("spring.datasource.password", "disabled")
                .withProperty("spring.flyway.enabled", "false")
                .withProperty("spring.sql.init.mode", "never")
                .withProperty("spring.jpa.hibernate.ddl-auto", "none")
                .withProperty("spring.jpa.open-in-view", "false")
                .withProperty("spring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access", "false")
                .withProperty("spring.jpa.properties.hibernate.cache.use_second_level_cache", "false")
                .withProperty("spring.jpa.properties.hibernate.cache.use_query_cache", "false")
                .withProperty("spring.jpa.properties.hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect")
                .withProperty("spring.jpa.database-platform", "org.hibernate.dialect.PostgreSQLDialect")
                .withProperty("spring.jpa.database", "postgresql");
    }

    @Test void explicitOfflineWorksWithoutCognitoOrRegistryCredentials() {
        assertDoesNotThrow(() -> RuntimeModeGuard.requireSafe(local(RuntimeModeGuard.OFFLINE, "8082", "myrtle_trip")));
    }

    @Test void oldOfflinePortIsNoLongerAnAllowedRuntime() {
        assertThrows(IllegalStateException.class, () -> RuntimeModeGuard.requireSafe(local(RuntimeModeGuard.OFFLINE, "8080", "myrtle_trip")));
    }

    @Test void isolatedE2eStillWorks() {
        assertDoesNotThrow(() -> RuntimeModeGuard.requireSafe(local("e2e", "8081", "myrtle_trip_e2e_test")));
    }

    @Test void explicitSecureConfigurationWorks() {
        assertDoesNotThrow(() -> RuntimeModeGuard.requireSafe(secure().withProperty("GEM_DEV_UI_MODE","direct")));
        assertDoesNotThrow(() -> RuntimeModeGuard.requireSafe(secure().withProperty("GEM_DEV_UI_MODE","vite")));
        assertThrows(IllegalStateException.class,
                () -> RuntimeModeGuard.requireSafe(secure().withProperty("GEM_DEV_UI_MODE","https://untrusted.example")));
    }

    @Test void noDefaultOrUnknownOrCombinedMode() {
        var env = local(RuntimeModeGuard.OFFLINE, "8082", "myrtle_trip");
        env.setActiveProfiles();
        assertThrows(IllegalStateException.class, () -> RuntimeModeGuard.requireSafe(env));
        env.setActiveProfiles("prod");
        assertThrows(IllegalStateException.class, () -> RuntimeModeGuard.requireSafe(env));
        env.setActiveProfiles(RuntimeModeGuard.OFFLINE, RuntimeModeGuard.SECURE);
        assertThrows(IllegalStateException.class, () -> RuntimeModeGuard.requireSafe(env));
    }

    @Test void offlineNeverTargetsProdRemoteOrAlternateDatabases() {
        var env = local(RuntimeModeGuard.OFFLINE, "8082", "myrtle_trip");
        for (String url : new String[] {
                "jdbc:postgresql://localhost:5432/myrtle_trip_prod",
                "jdbc:postgresql://remote.example:5432/myrtle_trip",
                "jdbc:postgresql://localhost:5432/myrtle_trip_e2e_test",
                "jdbc:postgresql://localhost:5432/myrtle_trip?options=other"
        }) {
            env.setProperty("spring.datasource.url", url);
            assertThrows(IllegalStateException.class, () -> RuntimeModeGuard.requireSafe(env));
        }
    }

    @Test void noPublicListenersOrForwardedHeadersOrLiveMail() {
        var env = local(RuntimeModeGuard.OFFLINE, "8082", "myrtle_trip");
        env.setProperty("server.address","0.0.0.0");
        assertThrows(IllegalStateException.class, () -> RuntimeModeGuard.requireSafe(env));
        env.setProperty("server.address","127.0.0.1");
        env.setProperty("server.forward-headers-strategy","framework");
        assertThrows(IllegalStateException.class, () -> RuntimeModeGuard.requireSafe(env));
        env.setProperty("server.forward-headers-strategy","none");
        env.setProperty("gem.mail.mode","smtp");
        assertThrows(IllegalStateException.class, () -> RuntimeModeGuard.requireSafe(env));
    }

    @Test void secureCannotRestoreOrdinaryDatasourceOrStartupSql() {
        var env = secure();
        env.setProperty("spring.datasource.url","jdbc:postgresql://localhost:5432/myrtle_trip");
        assertThrows(IllegalStateException.class, () -> RuntimeModeGuard.requireSafe(env));
        var flyway = secure().withProperty("spring.flyway.enabled","true");
        assertThrows(IllegalStateException.class, () -> RuntimeModeGuard.requireSafe(flyway));
    }

    @Test void secureCannotUseOpenPersistenceContextOrEntityCaches() {
        for (String property : new String[] {"spring.jpa.open-in-view",
                "spring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access",
                "spring.jpa.properties.hibernate.cache.use_second_level_cache",
                "spring.jpa.properties.hibernate.cache.use_query_cache"}) {
            var env = secure().withProperty(property,"true");
            assertThrows(IllegalStateException.class, () -> RuntimeModeGuard.requireSafe(env));
        }
    }
}
