package com.example.platform.framework.security.jwt;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("admin.security")
record AdminJwtProperties(String issuer, String audience, String jwkSetUri,
                          @DefaultValue("2s") Duration connectTimeout, @DefaultValue("3s") Duration readTimeout) {
    private static final int MAX_ISSUER_LENGTH = 320;
    private static final int MAX_PORT = 65535;

    AdminJwtProperties {
        validateTimeout(connectTimeout);
        validateTimeout(readTimeout);
        if (issuer == null || issuer.isBlank() || issuer.length() > MAX_ISSUER_LENGTH) {
            throw new IllegalArgumentException("admin.security.issuer must contain 1 to " + MAX_ISSUER_LENGTH + " characters");
        }
        if (audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("admin.security.audience is required");
        }
        if (jwkSetUri == null || jwkSetUri.isBlank()) {
            throw new IllegalArgumentException("admin.security.jwk-set-uri is required");
        }
        if (!isAllowedJwkSetUri(jwkSetUri)) {
            throw new IllegalArgumentException("admin.security.jwk-set-uri must be an HTTPS endpoint");
        }
    }

    private static void validateTimeout(Duration timeout) {
        if (timeout.compareTo(Duration.ofMillis(1)) < 0
                || timeout.compareTo(Duration.ofMillis(Integer.MAX_VALUE)) > 0) {
            throw new IllegalArgumentException("JWT timeouts must be positive and fit in milliseconds");
        }
    }

    private static boolean isAllowedJwkSetUri(String value) {
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException ex) {
            // Parser errors include the full configured URL, which may contain secrets.
            return false;
        }
        int port = uri.getPort();
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null
                || port == 0 || port > MAX_PORT) {
            return false;
        }
        // Integration tests serve temporary public keys on a loopback port.
        return "https".equalsIgnoreCase(uri.getScheme())
                || ("http".equalsIgnoreCase(uri.getScheme()) && "127.0.0.1".equals(uri.getHost()) && port > 0);
    }
}
