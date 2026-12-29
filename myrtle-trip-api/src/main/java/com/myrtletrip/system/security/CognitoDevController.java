package com.myrtletrip.system.security;

import org.springframework.http.HttpStatus;
import org.springframework.http.CacheControl;
import java.net.URI;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.util.HtmlUtils;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

@RestController
@Profile("gem-secure-dev")
class CognitoDevController {
    private final CognitoDevSettings settings;
    private final RegistryAuthorization authorization;

    CognitoDevController(CognitoDevSettings settings, RegistryAuthorization authorization) {
        this.settings = settings;
        this.authorization = authorization;
    }

    @GetMapping(value = "/", produces = MediaType.TEXT_HTML_VALUE)
    String home(@RequestAttribute("_csrf") CsrfToken csrf) {
        return """
                <!doctype html><html lang="en"><head><meta charset="utf-8">
                <title>GEM DEV authentication</title></head><body>
                <h1>GEM DEV authentication test</h1>
                <p>Secure GEM DEV preview. Authenticated group administration. Communications and participant links are not enabled.</p>
                <p><a href="/secure/">Open Secure DEV UI</a></p>
                <p><a href="/oauth2/authorization/cognito">Sign in with Cognito</a></p>
                <p><a href="/api/auth/session">Check session</a></p>
                <p><a href="/api/auth/permissions">Check registry permissions</a></p>
                <form method="post" action="/logout">
                  <input type="hidden" name="%s" value="%s">
                  <button type="submit">Sign out</button>
                </form>
                </body></html>
                """.formatted(HtmlUtils.htmlEscape(csrf.getParameterName()), HtmlUtils.htmlEscape(csrf.getToken()));
    }

    @GetMapping("/api/auth/session")
    ResponseEntity<?> session(@AuthenticationPrincipal OidcUser principal) {
        try {
            if (principal == null) return unauthorized();
            Instant now = Instant.now();
            var identity = CognitoIdentity.from(principal.getIdToken(), settings, now);
            var evidence = CognitoMfa.from(principal.getIdToken(), now);
            return ResponseEntity.ok(new SessionView(true, false,
                    identity.issuer(), identity.subject(), identity.verifiedEmail(),
                    evidence, "Identity verified. Select an authorized group before requesting group data."));
        } catch (RuntimeException ex) {
            return unauthorized();
        }
    }

    @GetMapping("/api/auth/permissions")
    ResponseEntity<?> permissions(@AuthenticationPrincipal OidcUser principal) {
        if (principal == null) return unauthorized();
        final CognitoIdentity identity;
        Instant now = Instant.now();
        try {
            identity = CognitoIdentity.from(principal.getIdToken(), settings, now);
        } catch (RuntimeException invalid) {
            return unauthorized();
        }
        try {
            var evidence = CognitoMfa.from(principal.getIdToken(), now);
            var rights = authorization.resolve(identity, evidence);
            return ResponseEntity.ok(new PermissionView(true, false, rights.systemAdministrator(),
                    evidence, rights.authorizedGroups()));
        } catch (RegistryAuthorization.Denied denied) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "authorized", false, "message", "GEM access denied."));
        } catch (RegistryAuthorization.Unavailable unavailable) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of(
                    "authorized", false, "message", "GEM authorization unavailable."));
        }
    }

    // Token is for same-origin administrative mutations and HTML POST logout.
    // No OAuth provider token, registry query or group connection is exposed.
    @GetMapping("/api/auth/csrf")
    ResponseEntity<?> csrf(@RequestAttribute("_csrf") CsrfToken csrf) {
        if (CognitoDevSecurity.currentIdentity(settings) == null) return unauthorized();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new CsrfView(csrf.getParameterName(), csrf.getHeaderName(), csrf.getToken()));
    }

    @GetMapping("/signed-out")
    ResponseEntity<Void> signedOut() {
        return ResponseEntity.status(HttpStatus.SEE_OTHER)
                .location(URI.create("/secure/")).cacheControl(CacheControl.noStore()).build();
    }

    record CsrfView(String parameterName, String headerName, String token) {}

    @GetMapping("/auth-error")
    ResponseEntity<?> authError() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of(
                "authenticated", false, "message", "Sign-in was not completed. Return to http://localhost:8082/ to retry."));
    }

    private static ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("authenticated", false));
    }

    record SessionView(boolean authenticated, boolean gemGroupAccess, String issuer,
                       String subject, String verifiedEmail, CognitoMfa.Evidence mfaEvidence, String message) {}
    record PermissionView(boolean authorized, boolean groupScopeOpened, boolean systemAdministrator,
                          CognitoMfa.Evidence mfaEvidence,
                          java.util.List<RegistryAuthorization.GroupOption> authorizedGroups) {}
}
