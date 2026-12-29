package com.myrtletrip.system.security;

import org.springframework.core.env.Environment;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** Fixed DEV Cognito endpoints; never accept issuer or URLs supplied by a browser. */
record CognitoDevSettings(String region, String userPoolId, String clientId,
                          String clientSecret, String domainPrefix) {
    static final String CALLBACK = "http://localhost:8082/login/oauth2/code/cognito";
    static final String SIGNED_OUT = "http://localhost:8082/signed-out";

    CognitoDevSettings {
        require(region != null && region.matches("(?:us|eu|ap|ca|sa|me|af|il|mx)-[a-z]+-[1-9][0-9]*"),
                "GEM_COGNITO_REGION");
        require(userPoolId != null && userPoolId.matches(region + "_[A-Za-z0-9]{1,64}"),
                "GEM_COGNITO_USER_POOL_ID");
        require(clientId != null && clientId.matches("[A-Za-z0-9]{10,128}"),
                "GEM_COGNITO_CLIENT_ID");
        require(clientSecret != null && clientSecret.matches("[A-Za-z0-9+/_=-]{16,256}"),
                "GEM_COGNITO_CLIENT_SECRET");
        require(domainPrefix != null && domainPrefix.matches("gem-dev-[0-9]{12}-" + region),
                "GEM_COGNITO_DOMAIN_PREFIX");
    }

    static CognitoDevSettings from(Environment env) {
        return new CognitoDevSettings(
                env.getProperty("GEM_COGNITO_REGION"),
                env.getProperty("GEM_COGNITO_USER_POOL_ID"),
                env.getProperty("GEM_COGNITO_CLIENT_ID"),
                env.getProperty("GEM_COGNITO_CLIENT_SECRET"),
                env.getProperty("GEM_COGNITO_DOMAIN_PREFIX"));
    }

    String issuer() {
        return "https://cognito-idp." + region + ".amazonaws.com/" + userPoolId;
    }

    String domain() {
        return "https://" + domainPrefix + ".auth." + region + ".amazoncognito.com";
    }

    String logoutUrl() {
        return domain() + "/logout?client_id=" + clientId + "&logout_uri="
                + URLEncoder.encode(SIGNED_OUT, StandardCharsets.UTF_8);
    }

    @Override public String toString() {
        return "CognitoDevSettings[region=" + region + ", userPoolId=" + userPoolId
                + ", clientId=" + clientId + ", clientSecret=redacted, domainPrefix=" + domainPrefix + "]";
    }

    private static void require(boolean valid, String variable) {
        if (!valid) throw new IllegalArgumentException("Missing or invalid local DEV configuration: " + variable);
    }
}
