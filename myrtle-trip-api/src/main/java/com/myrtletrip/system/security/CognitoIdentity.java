package com.myrtletrip.system.security;

import org.springframework.security.oauth2.core.oidc.OidcIdToken;

import java.time.Instant;

/**
 * Identity only. Constructed from the ID token already verified by Spring
 * Security's OIDC code-flow provider, never from a browser parameter/email.
 * Additional Cognito-specific checks do not replace signature/nonce validation.
 */
record CognitoIdentity(String issuer, String subject, String verifiedEmail) {
    static CognitoIdentity from(OidcIdToken token, CognitoDevSettings settings, Instant now) {
        if (token == null || token.getIssuer() == null
                || !settings.issuer().equals(token.getIssuer().toString())
                || !"id".equals(token.getClaimAsString("token_use"))
                || token.getAudience() == null || !token.getAudience().contains(settings.clientId())
                || token.getSubject() == null || token.getSubject().isBlank()
                || token.getExpiresAt() == null || !token.getExpiresAt().isAfter(now)) {
            throw new IllegalArgumentException("Unexpected or expired Cognito identity.");
        }
        String email = Boolean.TRUE.equals(token.getEmailVerified()) ? token.getEmail() : null;
        return new CognitoIdentity(settings.issuer(), token.getSubject(), email);
    }
}
