package com.myrtletrip.system.security;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

public class DevMfaPolicyTest {
    // Reuse the complete local guard fixture, including no startup schema changes.
    public static DevMfaPolicy relaxed() {
        return DevMfaPolicy.from(RuntimeModeGuardTest.secure().withProperty("GEM_DEV_REQUIRE_MFA","false"));
    }

    @Test void requiredByDefaultAndExplicitTrue() {
        assertTrue(DevMfaPolicy.required().isRequired());
        assertFalse(DevMfaPolicy.required().permits(false));
        assertTrue(DevMfaPolicy.required().permits(true));
        assertTrue(DevMfaPolicy.from(RuntimeModeGuardTest.secure()).isRequired());
        assertTrue(DevMfaPolicy.from(RuntimeModeGuardTest.secure().withProperty("GEM_DEV_REQUIRE_MFA","true")).isRequired());
    }

    @Test void explicitRelaxationIsPolicyOnly() {
        assertFalse(relaxed().isRequired());
        assertTrue(relaxed().permits(false));
    }

    @Test void rejectsMalformedOrUnsafeRelaxation() {
        for (String value : new String[]{"", "FALSE", "no", "0"}) {
            assertThrows(IllegalStateException.class, () ->
                    DevMfaPolicy.from(RuntimeModeGuardTest.secure().withProperty("GEM_DEV_REQUIRE_MFA",value)));
        }
        assertThrows(IllegalStateException.class, () -> DevMfaPolicy.from(RuntimeModeGuardTest.secure()
                .withProperty("GEM_DEV_REQUIRE_MFA","false").withProperty("server.address","0.0.0.0")));
        var prod = RuntimeModeGuardTest.secure().withProperty("GEM_DEV_REQUIRE_MFA","false");
        prod.setActiveProfiles("prod");
        assertThrows(IllegalStateException.class, () -> DevMfaPolicy.from(prod));
        var mixed = RuntimeModeGuardTest.secure().withProperty("GEM_DEV_REQUIRE_MFA","false");
        mixed.setActiveProfiles("gem-secure-dev","prod");
        assertThrows(IllegalStateException.class, () -> DevMfaPolicy.from(mixed));
        assertThrows(IllegalStateException.class, () -> RuntimeModeGuard.requireSafe(
                RuntimeModeGuardTest.local("gem-offline-dev","8082","myrtle_trip")
                        .withProperty("GEM_DEV_REQUIRE_MFA","false")));
        assertThrows(IllegalStateException.class, () -> RuntimeModeGuard.requireSafe(
                RuntimeModeGuardTest.local("e2e","8081","myrtle_trip_e2e_test")
                        .withProperty("GEM_DEV_REQUIRE_MFA","false")));
    }
}
