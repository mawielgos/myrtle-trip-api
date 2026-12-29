package com.myrtletrip.system.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CognitoIdentityTest {
    private static final CognitoDevSettings SETTINGS = CognitoDevSettingsTest.settings();
    private static final Instant NOW = Instant.parse("2026-12-28T18:00:00Z");

    static Map<String,Object> claims() {
        return new HashMap<>(Map.of(
                "iss", SETTINGS.issuer(), "sub", "fixture-subject",
                "aud", List.of(SETTINGS.clientId()), "token_use", "id",
                "email", "fixture@example.invalid", "email_verified", true));
    }

    private OidcIdToken token(Map<String,Object> claims) {
        return new OidcIdToken("fixture-id-token", NOW.minusSeconds(60), NOW.plusSeconds(60), claims);
    }

    @Test
    void extractsOnlyStableIdentityAndVerifiedEmail() {
        var identity = CognitoIdentity.from(token(claims()), SETTINGS, NOW);
        assertEquals(SETTINGS.issuer(), identity.issuer());
        assertEquals("fixture-subject", identity.subject());
        assertEquals("fixture@example.invalid", identity.verifiedEmail());
    }

    @Test
    void ignoresUnverifiedEmailAndProviderGroupClaims() {
        var claims = claims();
        claims.put("email_verified", false);
        claims.put("cognito:groups", List.of("SystemAdmin"));
        var identity = CognitoIdentity.from(token(claims), SETTINGS, NOW);
        assertNull(identity.verifiedEmail());
        assertEquals("fixture-subject", identity.subject());
    }

    @Test
    void rejectsAccessTokenAndMissingTokenUse() {
        var claims = claims();
        claims.put("token_use", "access");
        assertThrows(IllegalArgumentException.class, () -> CognitoIdentity.from(token(claims), SETTINGS, NOW));
        claims.remove("token_use");
        assertThrows(IllegalArgumentException.class, () -> CognitoIdentity.from(token(claims), SETTINGS, NOW));
    }

    @Test
    void rejectsWrongIssuer() {
        var claims = claims();
        claims.put("iss", "https://cognito-idp.us-east-2.amazonaws.com/us-east-2_OtherPool");
        assertThrows(IllegalArgumentException.class, () -> CognitoIdentity.from(token(claims), SETTINGS, NOW));
    }

    @Test
    void rejectsWrongClientAudience() {
        var claims = claims();
        claims.put("aud", List.of("another-client"));
        assertThrows(IllegalArgumentException.class, () -> CognitoIdentity.from(token(claims), SETTINGS, NOW));
    }

    @Test
    void rejectsMissingSubject() {
        var claims = claims();
        claims.remove("sub");
        assertThrows(IllegalArgumentException.class, () -> CognitoIdentity.from(token(claims), SETTINGS, NOW));
    }

    @Test
    void rejectsExpiredIdentityEvenWithAuthenticatedSession() {
        var expired = new OidcIdToken("fixture-id-token", NOW.minusSeconds(60), NOW.minusSeconds(1), claims());
        assertThrows(IllegalArgumentException.class, () -> CognitoIdentity.from(expired, SETTINGS, NOW));
    }
}
