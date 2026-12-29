package com.myrtletrip.system.security;

import org.springframework.security.oauth2.core.oidc.OidcIdToken;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * Evaluate only server-validated Cognito ID token claims, never a browser
 * value, a user's stated preference, or the fact that TOTP was enrolled.
 * The Cognito authentication-strength claims may be absent during rollout.
 */
final class CognitoMfa {
    enum Evidence { VERIFIED, MISSING, INSUFFICIENT }

    private static final Set<String> PASSWORD_TOTP = Set.of("pwd", "otp", "mfa");
    private static final Duration MAX_AUTH_AGE = Duration.ofMinutes(30);

    private CognitoMfa() {}

    // Called only after CognitoIdentity.from has accepted the verified ID token.
    static Evidence from(OidcIdToken token, Instant now) {
        if (token == null) return Evidence.MISSING;
        Object acr = token.getClaims().get("acr");
        Object amr = token.getClaims().get("amr");
        if (acr == null || amr == null) return Evidence.MISSING;
        if (!"urn:cognito:loa:4".equals(acr)
                || !(amr instanceof List<?> methods)
                || methods.size() != PASSWORD_TOTP.size()
                || !methods.containsAll(PASSWORD_TOTP)
                || token.getClaims().containsKey("identities")) {
            return Evidence.INSUFFICIENT;
        }
        try {
            Instant authTime = token.getAuthenticatedAt();
            if (authTime == null || authTime.isAfter(now)
                    || !authTime.plus(MAX_AUTH_AGE).isAfter(now)) {
                return Evidence.INSUFFICIENT;
            }
        } catch (RuntimeException malformedClaim) {
            return Evidence.INSUFFICIENT;
        }
        return Evidence.VERIFIED;
    }
}
