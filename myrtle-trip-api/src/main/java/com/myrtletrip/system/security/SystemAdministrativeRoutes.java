package com.myrtletrip.system.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.regex.Pattern;

/** Explicit control-plane surface, disjoint from all group routes. */
final class SystemAdministrativeRoutes {
    private static final String ID = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final Pattern GROUP = Pattern.compile("/api/system/groups/" + ID + "(?:/status)?");
    private static final Pattern USER = Pattern.compile("/api/system/users/" + ID);
    private static final Pattern RESEND = Pattern.compile("/api/system/users/" + ID + "/resend-invitation");
    private static final Pattern REQUEST = Pattern.compile("/api/system/requests/" + ID + "/(?:approve|reject)");

    static boolean matches(HttpServletRequest request) {
        if (!request.getContextPath().isEmpty()) return false;
        String path = request.getRequestURI();
        return switch (request.getMethod()) {
            case "GET" -> "/api/system/overview".equals(path);
            case "POST" -> "/api/system/groups".equals(path) || "/api/system/access-request".equals(path)
                    || "/api/system/invitations".equals(path) || RESEND.matcher(path).matches() || REQUEST.matcher(path).matches();
            case "PUT" -> GROUP.matcher(path).matches() || USER.matcher(path).matches();
            default -> false;
        };
    }

    private SystemAdministrativeRoutes() {}
}
