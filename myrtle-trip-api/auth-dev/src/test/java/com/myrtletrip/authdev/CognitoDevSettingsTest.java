package com.myrtletrip.authdev;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.*;

class CognitoDevSettingsTest {
    static final String REGION = "us-east-2";
    static final String POOL = "us-east-2_DevFixture";
    static final String CLIENT = "gemdevclient123456";
    static final String SECRET = "fixture-secret-never-log-1234";
    static final String DOMAIN = "gem-dev-123456789012-us-east-2";

    static CognitoDevSettings settings() {
        return new CognitoDevSettings(REGION, POOL, CLIENT, SECRET, DOMAIN);
    }

    @Test
    void fixedIssuerDomainAndLogoutWithoutSecret() {
        var settings = settings();
        assertEquals("https://cognito-idp.us-east-2.amazonaws.com/us-east-2_DevFixture", settings.issuer());
        assertEquals("https://gem-dev-123456789012-us-east-2.auth.us-east-2.amazoncognito.com", settings.domain());
        assertTrue(settings.logoutUrl().endsWith("logout_uri=http%3A%2F%2Flocalhost%3A8082%2Fsigned-out"));
        assertFalse(settings.logoutUrl().contains(SECRET));
        assertFalse(settings.toString().contains(SECRET));
    }

    @ParameterizedTest
    @ValueSource(strings={"", "https://evil.example", "gem-prod-123456789012-us-east-2",
            "gem-dev-123456789012-us-east-1", "gem-dev-123456789012-us-east-2/path"})
    void rejectsAnythingExceptExpectedDevDomain(String value) {
        assertThrows(IllegalArgumentException.class,
                () -> new CognitoDevSettings(REGION, POOL, CLIENT, SECRET, value));
    }

    @Test
    void rejectsWrongPoolRegionAndInvalidCredentials() {
        assertThrows(IllegalArgumentException.class,
                () -> new CognitoDevSettings(REGION, "us-west-2_ProdFixture", CLIENT, SECRET, DOMAIN));
        assertThrows(IllegalArgumentException.class,
                () -> new CognitoDevSettings(REGION, POOL, "client?url=other", SECRET, DOMAIN));
        assertThrows(IllegalArgumentException.class,
                () -> new CognitoDevSettings(REGION, POOL, CLIENT, "", DOMAIN));
    }

    @Test
    void missingConfigurationIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> CognitoDevSettings.from(new MockEnvironment()));
    }

    @Test
    void localServerGuardRejectsWrongAddressOrPort() {
        var env = new MockEnvironment().withProperty("server.address", "127.0.0.1")
                .withProperty("server.port", "8082").withProperty("server.forward-headers-strategy", "none");
        assertDoesNotThrow(() -> CognitoDevApplication.requireLoopback(env));
        env.setProperty("server.address", "0.0.0.0");
        assertThrows(IllegalStateException.class, () -> CognitoDevApplication.requireLoopback(env));
        env.setProperty("server.address", "127.0.0.1");
        env.setProperty("server.port", "8080");
        assertThrows(IllegalStateException.class, () -> CognitoDevApplication.requireLoopback(env));
    }
}
