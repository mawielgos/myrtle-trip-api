package com.myrtletrip.system.security;

import org.springframework.core.env.Environment;
import java.net.URI;
import java.util.Set;

/** Fail closed before the ordinary Spring server can open a database. */
public final class RuntimeModeGuard {
    public static final String OFFLINE = "gem-offline-dev";
    public static final String SECURE = "gem-secure-dev";
    private static final Set<String> MODES = Set.of(OFFLINE, SECURE, "e2e");

    private RuntimeModeGuard() {}

    public static void requireSafe(Environment env) {
        String[] active = env.getActiveProfiles();
        require(active.length == 1 && MODES.contains(active[0]),
                "Select exactly one supported local GEM profile: gem-offline-dev, gem-secure-dev or e2e.");
        String mode = active[0];
        String mfa = env.getProperty("GEM_DEV_REQUIRE_MFA", "true");
        require("true".equals(mfa) || "false".equals(mfa),
                "GEM_DEV_REQUIRE_MFA must be exactly true or false.");
        require(!"false".equals(mfa) || SECURE.equals(mode),
                "Only the loopback Secure DEV profile may relax MFA.");
        String port = "e2e".equals(mode) ? "8081" : "8082";
        require("127.0.0.1".equals(env.getProperty("server.address"))
                && port.equals(env.getProperty("server.port"))
                && "none".equalsIgnoreCase(env.getProperty("server.forward-headers-strategy"))
                && env.getProperty("server.servlet.context-path", "").isEmpty()
                && !Boolean.parseBoolean(env.getProperty("server.ssl.enabled", "false")),
                "Local GEM profile requires fixed loopback HTTP address, port and no proxy/context.");
        if (SECURE.equals(mode)) {
            LocalDevUi.from(env);
            require("jdbc:gem:scope-required".equals(env.getProperty("spring.datasource.url"))
                    && "disabled".equals(env.getProperty("spring.datasource.username"))
                    && "disabled".equals(env.getProperty("spring.datasource.password")),
                    "Secure profile must have no ordinary datasource fallback.");
            require("false".equalsIgnoreCase(env.getProperty("spring.flyway.enabled"))
                    && "never".equals(env.getProperty("spring.sql.init.mode"))
                    && "none".equals(env.getProperty("spring.jpa.hibernate.ddl-auto"))
                    && "false".equalsIgnoreCase(env.getProperty("spring.jpa.open-in-view"))
                    && "false".equalsIgnoreCase(env.getProperty("spring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access"))
                    && "false".equalsIgnoreCase(env.getProperty("spring.jpa.properties.hibernate.cache.use_second_level_cache"))
                    && "false".equalsIgnoreCase(env.getProperty("spring.jpa.properties.hibernate.cache.use_query_cache"))
                    && "org.hibernate.dialect.PostgreSQLDialect".equals(env.getProperty("spring.jpa.properties.hibernate.dialect"))
                    && "org.hibernate.dialect.PostgreSQLDialect".equals(env.getProperty("spring.jpa.database-platform"))
                    && "postgresql".equalsIgnoreCase(env.getProperty("spring.jpa.database")),
                    "Secure profile requires no startup tenant SQL, no OSIV and no shared entity caches.");
            require("capture".equalsIgnoreCase(env.getProperty("gem.mail.mode"))
                    && !Boolean.parseBoolean(env.getProperty("gem.participant-only", "false")),
                    "Secure DEV preview permits capture-only mail and no separate participant server.");
        } else {
            String db = "e2e".equals(mode) ? "myrtle_trip_e2e_test" : "myrtle_trip";
            require(localDatabase(env.getProperty("spring.datasource.url", ""), db),
                    "Offline/e2e profile requires its exact local DEV or E2E database; PROD is not allowed.");
            if (OFFLINE.equals(mode)) {
                require(!"smtp".equalsIgnoreCase(env.getProperty("gem.mail.mode","").strip()),
                        "Offline DEV profile cannot send live mail.");
            } // The existing e2e transport independently forces capture mode.
        }
    }

    private static boolean localDatabase(String value, String database) {
        try {
            if (!value.startsWith("jdbc:postgresql://")) return false;
            URI uri = URI.create(value.substring("jdbc:".length()));
            return ("localhost".equalsIgnoreCase(uri.getHost()) || "127.0.0.1".equals(uri.getHost()))
                    && uri.getPort() == 5432 && ("/" + database).equals(uri.getPath())
                    && uri.getRawQuery() == null && uri.getRawUserInfo() == null && uri.getRawFragment() == null;
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
