package com.myrtletrip.system.security;

import org.springframework.http.HttpStatus;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import java.net.URI;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

@RestController
@Profile("gem-secure-dev")
class CognitoDevController {
    private static final Logger LOG = LoggerFactory.getLogger(CognitoDevController.class);
    private static final String INVITATION_CHECKED = CognitoDevController.class.getName() + ".invitationChecked";
    private final CognitoDevSettings settings;
    private final RegistryAuthorization authorization;
    private final SystemAdministrationService system;
    private final LocalDevUi ui;
    private final DevMfaPolicy mfaPolicy;

    CognitoDevController(CognitoDevSettings settings, RegistryAuthorization authorization, Environment environment,
                         SystemAdministrationService system) {
        this.settings = settings;
        this.authorization = authorization;
        this.system = system;
        this.ui = LocalDevUi.from(environment);
        this.mfaPolicy = DevMfaPolicy.from(environment);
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
                    evidence, mfaPolicy.isRequired(), "Identity verified. Select an authorized group before requesting group data."));
        } catch (RuntimeException ex) {
            return unauthorized();
        }
    }

    @GetMapping("/api/auth/permissions")
    ResponseEntity<?> permissions(@AuthenticationPrincipal OidcUser principal, HttpServletRequest request) {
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
            recordInvitationAcceptance(identity, request);
            return ResponseEntity.ok(new PermissionView(true, false, rights.systemAdministrator(),
                    evidence, mfaPolicy.isRequired(), rights.authorizedGroups()));
        } catch (RegistryAuthorization.Denied denied) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "authorized", false, "message", "GEM access denied."));
        } catch (RegistryAuthorization.Unavailable unavailable) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of(
                    "authorized", false, "message", "GEM authorization unavailable."));
        }
    }

    private void recordInvitationAcceptance(CognitoIdentity identity, HttpServletRequest request) {
        // This is an audit-only side effect, not an authorization cache. Recheck
        // rights on every request; only the successful audit check is session-local.
        var session = request.getSession(false);
        String key = identity.issuer() + "|" + identity.subject();
        if (session != null && key.equals(session.getAttribute(INVITATION_CHECKED))) return;
        try {
            system.recordInvitationAcceptance(identity);
            if (session != null) session.setAttribute(INVITATION_CHECKED, key);
        } catch (SystemAdministrationService.Failure unavailable) {
            // Do not deny otherwise authorized access because an audit check
            // failed. Retry on the next permissions request or new session.
            LOG.warn("GEM invitation acceptance audit could not be recorded.");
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
                .location(URI.create(ui.returnToUi(""))).cacheControl(CacheControl.noStore()).build();
    }

    record CsrfView(String parameterName, String headerName, String token) {}

    @GetMapping("/auth-error")
    ResponseEntity<?> authError() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of(
                "authenticated", false, "message", "Sign-in was not completed. Return to " + ui.origin() + "/ to retry."));
    }

    private static ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("authenticated", false));
    }

    record SessionView(boolean authenticated, boolean gemGroupAccess, String issuer,
                       String subject, String verifiedEmail, CognitoMfa.Evidence mfaEvidence, boolean mfaRequired, String message) {}
    record PermissionView(boolean authorized, boolean groupScopeOpened, boolean systemAdministrator,
                          CognitoMfa.Evidence mfaEvidence, boolean mfaRequired,
                          java.util.List<RegistryAuthorization.GroupOption> authorizedGroups) {}
}
