package com.example.platform.admin.security;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("admin.security")
record AdminJwtProperties(String issuer, String audience, String jwkSetUri, boolean allowHttpLoopback,
                          @DefaultValue("2s") Duration connectTimeout, @DefaultValue("3s") Duration readTimeout) {
    AdminJwtProperties {
        requireTimeout(connectTimeout);
        requireTimeout(readTimeout);
        if (issuer == null || issuer.isBlank() || issuer.length() > 320) {
            throw new IllegalArgumentException("admin.security.issuer must contain 1 to 320 characters");
        }
        if (audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("admin.security.audience is required");
        }
        if (jwkSetUri == null || jwkSetUri.isBlank()) {
            throw new IllegalArgumentException("admin.security.jwk-set-uri is required");
        }
        if (!isAllowedJwkSetUri(jwkSetUri, allowHttpLoopback)) {
            throw new IllegalArgumentException("admin.security.jwk-set-uri must be an HTTPS URL");
        }
    }

    private static void requireTimeout(Duration timeout) {
        if (timeout.compareTo(Duration.ofMillis(1)) < 0 || timeout.compareTo(Duration.ofMillis(Integer.MAX_VALUE)) > 0) {
            throw new IllegalArgumentException("JWT timeouts must fit a positive millisecond value");
        }
    }

    private static boolean isAllowedJwkSetUri(String value, boolean allowHttpLoopback) {
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException ex) {
            // The parser's exception message contains the full deployment setting.
            return false;
        }
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null
                || uri.getPort() == 0 || uri.getPort() > 65535) {
            return false;
        }
        // Only the literal loopback address used by local JWKS tests may use plaintext.
        return "https".equalsIgnoreCase(uri.getScheme())
                || (allowHttpLoopback && "http".equalsIgnoreCase(uri.getScheme()) && "127.0.0.1".equals(uri.getHost()));
    }
}
