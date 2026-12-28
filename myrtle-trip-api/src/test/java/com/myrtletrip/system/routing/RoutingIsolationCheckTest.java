package com.myrtletrip.system.routing;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RoutingIsolationCheckTest {
    private static final Map<String,String> ENV = Map.of(
            "GEM_ROUTING_DB_PORT", "5432",
            "GEM_ROUTING_SYSTEM_PASSWORD", "system-test-secret",
            "GEM_ROUTING_A_PASSWORD", "alpha-test-secret",
            "GEM_ROUTING_B_PASSWORD", "bravo-test-secret",
            "MYRTLE_DB_URL", "jdbc:postgresql://other-host/myrtle_trip_prod");

    @Test
    void generatesOnlyFixedLocalUrlsAndDistinctUsers() {
        var system = RoutingIsolationCheck.target(ENV, RoutingIsolationCheck.SYSTEM);
        var a = RoutingIsolationCheck.target(ENV, RoutingIsolationCheck.A);
        var b = RoutingIsolationCheck.target(ENV, RoutingIsolationCheck.B);
        assertEquals("jdbc:postgresql://127.0.0.1:5432/gem_system_e2e_test", system.url());
        assertEquals("jdbc:postgresql://127.0.0.1:5432/gem_routing_a_test", a.url());
        assertEquals("jdbc:postgresql://127.0.0.1:5432/gem_routing_b_test", b.url());
        assertNotEquals(a.username(), b.username());
        assertNotEquals(system.username(), a.username());
        assertFalse(a.toString().contains("alpha-test-secret"));
    }

    @ParameterizedTest
    @ValueSource(strings={"myrtle_trip", "myrtle_trip_prod", "myrtle_trip_e2e_test", "gem_system_dev", "gem_system"})
    void rejectsRealAndExistingDatabases(String name) {
        assertThrows(IllegalArgumentException.class, () -> RoutingIsolationCheck.target(ENV, name));
    }

    @ParameterizedTest
    @ValueSource(strings={"", "0", "65536", "5432/myrtle_trip_prod", "5432?user=postgres"})
    void rejectsInvalidPort(String port) {
        assertThrows(IllegalArgumentException.class, () -> RoutingIsolationCheck.target(Map.of(
                "GEM_ROUTING_DB_PORT", port, "GEM_ROUTING_A_PASSWORD", "secret"), RoutingIsolationCheck.A));
    }

    @Test
    void requiresPasswordAndExplicitMode() {
        assertThrows(IllegalArgumentException.class, () -> RoutingIsolationCheck.target(
                Map.of("GEM_ROUTING_DB_PORT", "5432"), RoutingIsolationCheck.A));
        assertThrows(IllegalArgumentException.class, () -> RoutingIsolationCheck.main(new String[0]));
    }
}
