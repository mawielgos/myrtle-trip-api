package com.myrtletrip.system.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static com.myrtletrip.system.security.CognitoMfa.Evidence.*;

class CognitoMfaTest {
    private static final Instant NOW = Instant.parse("2026-12-28T18:00:00Z");

    static Map<String,Object> verifiedClaims(Instant authTime) {
        var claims = CognitoIdentityTest.claims();
        claims.put("acr", "urn:cognito:loa:4");
        claims.put("amr", List.of("pwd", "otp", "mfa"));
        claims.put("auth_time", authTime);
        return claims;
    }

    private CognitoMfa.Evidence evidence(Map<String,Object> claims) {
        var token = new OidcIdToken("fixture-only", NOW.minusSeconds(30), NOW.plusSeconds(600), claims);
        return CognitoMfa.from(token, NOW);
    }

    @Test void verifiedPasswordPlusTotp() {
        assertEquals(VERIFIED, evidence(verifiedClaims(NOW.minusSeconds(60))));
    }
    @Test void missingClaimsFailClosed() {
        assertEquals(MISSING, evidence(CognitoIdentityTest.claims()));
        var claims = verifiedClaims(NOW);
        claims.remove("amr");
        assertEquals(MISSING, evidence(claims));
    }
    @Test void passwordOnlyDenied() {
        var claims = verifiedClaims(NOW);
        claims.put("amr", List.of("pwd"));
        claims.put("acr", "urn:cognito:loa:1");
        assertEquals(INSUFFICIENT, evidence(claims));
    }
    @Test void lowerStrengthEvenWithMfaDenied() {
        var claims = verifiedClaims(NOW);
        claims.put("acr", "urn:cognito:loa:3");
        assertEquals(INSUFFICIENT, evidence(claims));
    }
    @Test void otherFactorsDenied() {
        var claims = verifiedClaims(NOW);
        claims.put("amr", List.of("pwd", "sms", "mfa"));
        assertEquals(INSUFFICIENT, evidence(claims));
    }
    @Test void malformedAmrAndWrongAcrTypesDenied() {
        var claims = verifiedClaims(NOW);
        claims.put("amr", "pwd otp mfa");
        assertEquals(INSUFFICIENT, evidence(claims));
        claims = verifiedClaims(NOW);
        claims.put("acr", 4);
        assertEquals(INSUFFICIENT, evidence(claims));
    }
    @Test void absentOrStaleAuthTimeDenied() {
        var claims = verifiedClaims(NOW);
        claims.remove("auth_time");
        assertEquals(INSUFFICIENT, evidence(claims));
        assertEquals(INSUFFICIENT, evidence(verifiedClaims(NOW.minusSeconds(1800))));
    }
    @Test void futureOrFederatedAuthDenied() {
        assertEquals(INSUFFICIENT, evidence(verifiedClaims(NOW.plusSeconds(10))));
        var claims = verifiedClaims(NOW);
        claims.put("identities", List.of(Map.of("providerName", "external")));
        assertEquals(INSUFFICIENT, evidence(claims));
    }
}
