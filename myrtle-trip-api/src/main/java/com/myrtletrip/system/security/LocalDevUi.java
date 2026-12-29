package com.myrtletrip.system.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.env.Environment;

/** Fixed local browser origins only. The Cognito callback remains on the API. */
public enum LocalDevUi {
    DIRECT("http://localhost:8082", "localhost:8082"),
    VITE("http://localhost:5173", "localhost:5173");

    private final String origin;
    private final String host;

    LocalDevUi(String origin, String host) {
        this.origin = origin;
        this.host = host;
    }

    static LocalDevUi from(Environment env) {
        return switch (env.getProperty("GEM_DEV_UI_MODE", "direct")) {
            case "direct" -> DIRECT;
            case "vite" -> VITE;
            default -> throw new IllegalStateException("GEM_DEV_UI_MODE must be direct or vite.");
        };
    }

    String origin() { return origin; }

    /** Capture-only URL for the single configured local DEV group. */
    public static String secureParticipantCaptureUrl(Environment env) {
        if (env.getActiveProfiles().length != 1 || !RuntimeModeGuard.SECURE.equals(env.getActiveProfiles()[0])) {
            throw new IllegalStateException("Secure DEV capture URL requires Secure DEV.");
        }
        return from(env).origin() + "/participant?group=" + com.myrtletrip.system.routing.RoutedDevPools.GROUP_SLUG;
    }

    // Paths are formed only from fixed local routes, never a browser's
    // Host, Origin, X-Forwarded-* headers, redirect parameter or Referer.
    String returnToUi(String query) {
        return (this == VITE ? origin : "") + "/" + query;
    }

    boolean allows(HttpServletRequest request) {
        // Vite forwards the original Host, with changeOrigin=false.
        // An Origin for another port, a direct cross-origin request,
        // or a forged forwarded Host cannot pass this boundary.
        String requestHost = request.getHeader("Host");
        String requestOrigin = request.getHeader("Origin");
        return host.equals(requestHost) &&
                (requestOrigin == null || origin.equals(requestOrigin));
    }
}
