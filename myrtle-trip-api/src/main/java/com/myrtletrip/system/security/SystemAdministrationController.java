package com.myrtletrip.system.security;

import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
import java.util.UUID;
import static com.myrtletrip.system.security.SystemAdministrationService.*;

@RestController
@RequestMapping("/api/system")
@Profile("gem-secure-dev")
class SystemAdministrationController {
    private final CognitoDevSettings settings;
    private final SystemAdministrationService service;
    private final DevMfaPolicy mfaPolicy;
    SystemAdministrationController(CognitoDevSettings settings,SystemAdministrationService service,
                                   org.springframework.core.env.Environment environment) {
        this.settings=settings;
        this.service=service;
        this.mfaPolicy=DevMfaPolicy.from(environment);
    }
    private Caller caller() {
        var identity = CognitoDevSecurity.currentIdentity(settings);
        if (identity==null) throw new Failure(401,"Sign in again.");
        var auth=(org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken)
                org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        var user=(org.springframework.security.oauth2.core.oidc.user.OidcUser)auth.getPrincipal();
        try {
            var verified=CognitoIdentity.from(user.getIdToken(),settings,java.time.Instant.now());
            return new Caller(verified,identity.systemAdminMfaVerified());
        } catch (IllegalArgumentException expired) { throw new Failure(401,"Sign in again."); }
    }
    private Caller admin() {
        Caller caller=caller();
        if (!mfaPolicy.permits(caller.mfaVerified())) throw new Failure(403,"System Administration requires verified MFA.");
        return caller;
    }
    @GetMapping("/overview") ResponseEntity<Overview> overview() {
        return ok(service.overview(admin()));
    }
    @PostMapping("/invitations") ResponseEntity<Result> invite(@RequestBody InviteCommissioner input) {
        return ok(service.inviteCommissioner(admin(),input));
    }
    @PostMapping("/users/{id}/resend-invitation") ResponseEntity<Result> resend(@PathVariable UUID id) {
        return ok(service.resendInvitation(admin(),id));
    }
    @PostMapping("/groups") ResponseEntity<Result> create(@RequestBody CreateGroup input) {
        return ok(service.createGroup(admin(),input));
    }
    @PutMapping("/groups/{id}") ResponseEntity<Result> edit(@PathVariable UUID id,@RequestBody EditGroup input) {
        return ok(service.editGroup(admin(),id,input));
    }
    @PutMapping("/groups/{id}/status") ResponseEntity<Result> status(@PathVariable UUID id,@RequestBody GroupStatus input) {
        return ok(service.changeGroupStatus(admin(),id,input));
    }
    @PutMapping("/users/{id}") ResponseEntity<Result> user(@PathVariable UUID id,@RequestBody EditUser input) {
        return ok(service.editUser(admin(),id,input));
    }
    @PostMapping("/access-request") ResponseEntity<Result> request(@RequestBody RequestAccess input) {
        return ok(service.requestAccess(caller(),input));
    }
    @PostMapping("/requests/{id}/approve") ResponseEntity<Result> approve(@PathVariable UUID id,@RequestBody ApproveRequest input) {
        return ok(service.approve(admin(),id,input));
    }
    @PostMapping("/requests/{id}/reject") ResponseEntity<Result> reject(@PathVariable UUID id) {
        return ok(service.reject(admin(),id));
    }
    private static <T> ResponseEntity<T> ok(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }
    @ExceptionHandler(Failure.class)
    ResponseEntity<Map<String,String>> failure(Failure failure) {
        return ResponseEntity.status(failure.status).cacheControl(CacheControl.noStore()).body(Map.of("message",failure.getMessage()));
    }
}
