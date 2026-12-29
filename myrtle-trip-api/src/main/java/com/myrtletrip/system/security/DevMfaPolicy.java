package com.myrtletrip.system.security;

import org.springframework.core.env.Environment;

/** A server startup policy, never a replacement for signed Cognito MFA evidence.
 * The only relaxed instance can be constructed for the guarded loopback DEV runtime.
 */
public final class DevMfaPolicy {
    private final boolean required;

    private DevMfaPolicy(boolean required) { this.required = required; }

    public static DevMfaPolicy required() { return new DevMfaPolicy(true); }

    public static DevMfaPolicy from(Environment env) {
        RuntimeModeGuard.requireSafe(env);
        if (!RuntimeModeGuard.SECURE.equals(env.getActiveProfiles()[0])) {
            throw new IllegalStateException("DEV MFA policy requires Secure DEV.");
        }
        return new DevMfaPolicy(!"false".equals(env.getProperty("GEM_DEV_REQUIRE_MFA", "true")));
    }

    public boolean isRequired() { return required; }

    public boolean permits(boolean verified) { return required ? verified : true; }
}
