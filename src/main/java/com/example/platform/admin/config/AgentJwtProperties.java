package com.example.platform.admin.config;

import java.net.URI;
import java.net.URISyntaxException;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("agent.security")
record AgentJwtProperties(String issuer, String audience, String jwkSetUri) {
    private static final int MAX_ISSUER_LENGTH = 320;
    private static final int MAX_PORT = 65535;

    AgentJwtProperties {
        if (issuer == null || issuer.isBlank() || issuer.length() > MAX_ISSUER_LENGTH) {
            throw new IllegalArgumentException("agent.security.issuer must contain 1 to " + MAX_ISSUER_LENGTH + " characters");
        }
        if (audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("agent.security.audience is required");
        }
        if (jwkSetUri == null || jwkSetUri.isBlank()) {
            throw new IllegalArgumentException("agent.security.jwk-set-uri is required");
        }
        if (!isAllowedJwkSetUri(jwkSetUri)) {
            throw new IllegalArgumentException("agent.security.jwk-set-uri must be an HTTPS endpoint");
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
