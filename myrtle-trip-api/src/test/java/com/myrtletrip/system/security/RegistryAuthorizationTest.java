package com.myrtletrip.system.security;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.myrtletrip.system.security.CognitoMfa.Evidence.*;
import static org.junit.jupiter.api.Assertions.*;

class RegistryAuthorizationTest {
    private final CognitoIdentity user = new CognitoIdentity("https://issuer", "sub", "one@example.invalid");
    private final RegistryAuthorization.GroupOption assigned =
            new RegistryAuthorization.GroupOption(UUID.randomUUID(), "a", "Group A", true);

    private RegistryAuthorization service(boolean admin, List<RegistryAuthorization.GroupOption> groups) {
        return new RegistryAuthorization((issuer, subject) -> {
            assertEquals(user.issuer(), issuer);
            assertEquals(user.subject(), subject);
            return Optional.of(new RegistryAuthorization.Account(admin, groups));
        });
    }

    @Test void commissionerCanUseAssignedGroupsWithoutMfa() {
        var rights = service(false, List.of(assigned)).resolve(user, MISSING);
        assertFalse(rights.systemAdministrator());
        assertEquals(List.of(assigned), rights.authorizedGroups());
    }
    @Test void multipleCommissionerAssignments() {
        var second = new RegistryAuthorization.GroupOption(UUID.randomUUID(), "b", "Group B", true);
        assertEquals(List.of(assigned, second), service(false, List.of(assigned, second))
                .resolve(user, INSUFFICIENT).authorizedGroups());
    }
    @Test void administratorWithMfaAndNoActiveGroupsCanUseControlPlane() {
        var rights = service(true, List.of()).resolve(user, VERIFIED);
        assertTrue(rights.systemAdministrator());
        assertTrue(rights.authorizedGroups().isEmpty());
    }
    @Test void systemAdminMayAlsoBeCommissioner() {
        var other = new RegistryAuthorization.GroupOption(UUID.randomUUID(), "b", "Group B", false);
        var rights = service(true, List.of(assigned, other)).resolve(user, VERIFIED);
        assertTrue(rights.systemAdministrator());
        assertTrue(rights.authorizedGroups().getFirst().commissioner());
        assertFalse(rights.authorizedGroups().getLast().commissioner());
    }
    @Test void adminWithoutProofDeniedEvenWithCommissionerAssignment() {
        for (var evidence : List.of(MISSING, INSUFFICIENT)) {
            assertThrows(RegistryAuthorization.Denied.class,
                    () -> service(true, List.of(assigned)).resolve(user, evidence));
        }
        assertThrows(RegistryAuthorization.Denied.class,
                () -> service(true, List.of(assigned)).resolve(user, null));
    }
    @Test void unregisteredOrInactiveDeniedEvenWithMfa() {
        var auth = new RegistryAuthorization((i,s) -> Optional.empty());
        assertThrows(RegistryAuthorization.Denied.class, () -> auth.resolve(user, VERIFIED));
    }
    @Test void commissionerWithNoActiveGroupsDenied() {
        assertThrows(RegistryAuthorization.Denied.class,
                () -> service(false, List.of()).resolve(user, VERIFIED));
    }
    @Test void unavailableRegistryNeverGrantsPermissions() {
        var auth = new RegistryAuthorization((i,s) -> { throw new SQLException("do-not-leak"); });
        var ex = assertThrows(RegistryAuthorization.Unavailable.class, () -> auth.resolve(user, VERIFIED));
        assertFalse(ex.getMessage().contains("do-not-leak"));
    }
    @Test void eachResolutionRechecksRevocationAndNoEmailLookup() {
        var reads = new java.util.concurrent.atomic.AtomicInteger();
        var auth = new RegistryAuthorization((i,s) -> {
            assertEquals("https://issuer", i);
            assertEquals("sub", s);
            return reads.getAndIncrement() == 0
                    ? Optional.of(new RegistryAuthorization.Account(false, List.of(assigned)))
                    : Optional.empty();
        });
        assertEquals(1, auth.resolve(user, MISSING).authorizedGroups().size());
        assertThrows(RegistryAuthorization.Denied.class, () -> auth.resolve(user, VERIFIED));
    }
    @Test void relaxedLocalPolicyStillRequiresRegisteredActiveIdentityAndRoles() {
        var policy = DevMfaPolicyTest.relaxed();
        var admin = new RegistryAuthorization((i,s) -> Optional.of(new RegistryAuthorization.Account(true, List.of(assigned))), policy);
        assertTrue(admin.resolve(user, MISSING).systemAdministrator());
        assertEquals(1, admin.resolve(user, MISSING).authorizedGroups().size());
        assertThrows(RegistryAuthorization.Denied.class, () -> admin.resolve(null,MISSING));
        var unknown = new RegistryAuthorization((i,s) -> Optional.empty(), policy);
        assertThrows(RegistryAuthorization.Denied.class, () -> unknown.resolve(user,MISSING));
        var noRoles = new RegistryAuthorization((i,s) -> Optional.of(new RegistryAuthorization.Account(false, List.of())), policy);
        assertThrows(RegistryAuthorization.Denied.class, () -> noRoles.resolve(user,MISSING));
    }
    @Test void absentIdentityDoesNotConsultRegistry() {
        var auth = new RegistryAuthorization((i,s) -> { fail("Unexpected lookup"); return Optional.empty(); });
        assertThrows(RegistryAuthorization.Denied.class, () -> auth.resolve(null, VERIFIED));
    }
}
