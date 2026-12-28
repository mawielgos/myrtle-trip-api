package com.myrtletrip.system;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SystemRegistryBootstrapTest {
    private static Map<String, String> environment(String url) {
        return Map.of("GEM_SYSTEM_DB_URL", url, "GEM_SYSTEM_DB_USERNAME", "myrtle_app",
                "GEM_SYSTEM_DB_PASSWORD", "test-secret-never-log");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "jdbc:postgresql://localhost:5432/gem_system_dev",
            "jdbc:postgresql://127.0.0.1:5433/gem_system_dev"
    })
    void acceptsOnlyLocalSystemDevDatabase(String url) {
        var target = SystemRegistryBootstrap.localDevTarget(environment(url));
        assertEquals(url, target.url());
        assertFalse(target.toString().contains("test-secret-never-log"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "jdbc:postgresql://localhost:5432/myrtle_trip",
            "jdbc:postgresql://localhost:5432/myrtle_trip_prod",
            "jdbc:postgresql://localhost:5432/myrtle_trip_e2e_test",
            "jdbc:postgresql://localhost:5432/gem_system",
            "jdbc:postgresql://localhost:5432/gem_system_e2e_test",
            "jdbc:postgresql://db.example.com:5432/gem_system_dev",
            "jdbc:postgresql://localhost:5432/gem_system_dev?user=other",
            "jdbc:postgresql://localhost:5432/gem_system_dev?options=-c%20search_path=other",
            "jdbc:postgresql://localhost:99999/gem_system_dev"
    })
    void refusesTenantProductionRemoteAndAmbiguousUrls(String url) {
        assertThrows(IllegalArgumentException.class,
                () -> SystemRegistryBootstrap.localDevTarget(environment(url)));
    }

    @Test
    void requiresCredentialsAndExplicitMode() {
        assertThrows(IllegalArgumentException.class, () -> SystemRegistryBootstrap.localDevTarget(
                Map.of("GEM_SYSTEM_DB_URL", "jdbc:postgresql://localhost:5432/gem_system_dev")));
        assertThrows(IllegalArgumentException.class, () -> SystemRegistryBootstrap.main(new String[0]));
    }
}
