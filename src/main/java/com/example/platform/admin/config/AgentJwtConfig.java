package com.example.platform.admin.config;

import com.example.platform.agent.AgentModule;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

@Configuration(proxyBeanMethods = false)
@Profile(AgentModule.PROFILE)
@EnableConfigurationProperties(AgentJwtProperties.class)
class AgentJwtConfig {
    private static final int MAX_SUBJECT_LENGTH = 255;

    @Bean
    JwtDecoder agentJwtDecoder(AgentJwtProperties properties) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(properties.jwkSetUri())
                .jwsAlgorithm(SignatureAlgorithm.RS256).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(properties.issuer()),
                jwt -> validateAgentClaims(jwt, properties.audience())));
        return decoder;
    }

    private static OAuth2TokenValidatorResult validateAgentClaims(Jwt jwt, String audience) {
        // Creator-scoped idempotency requires a stable subject that fits the stored identity.
        String subject = jwt.getSubject();
        var audiences = jwt.getAudience();
        if (subject == null || subject.isBlank() || subject.length() > MAX_SUBJECT_LENGTH
                || jwt.getExpiresAt() == null || audiences == null || !audiences.contains(audience)) {
            return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
        }
        return OAuth2TokenValidatorResult.success();
    }
}
