package com.example.platform.admin.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("agent.security")
record AgentJwtProperties(String issuer, String audience, String jwkSetUri) {
    AgentJwtProperties {
        if (issuer == null || issuer.isBlank() || issuer.length() > 320) {
            throw new IllegalArgumentException("agent.security.issuer must contain 1 to 320 characters");
        }
        if (audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("agent.security.audience is required");
        }
        if (jwkSetUri == null || jwkSetUri.isBlank()) {
            throw new IllegalArgumentException("agent.security.jwk-set-uri is required");
        }
    }
}
