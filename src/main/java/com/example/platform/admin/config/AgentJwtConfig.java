package com.example.platform.admin.config;

import com.example.platform.agent.AgentModule;
import com.example.platform.user.config.H5AuthSettings;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

@Configuration(proxyBeanMethods = false)
@Profile({AgentModule.PROFILE, H5AuthSettings.PROFILE})
@EnableConfigurationProperties(AgentJwtProperties.class)
class AgentJwtConfig {
    @Bean
    JwtDecoder agentJwtDecoder(AgentJwtProperties properties) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(properties.jwkSetUri())
                .jwsAlgorithm(SignatureAlgorithm.RS256).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(properties.issuer()),
                jwt -> {
                    // This resource requires an exp claim and a stable subject for creator-scoped idempotency.
                    String subject = jwt.getSubject();
                    if (subject != null && !subject.isBlank() && subject.length() <= 255
                            && jwt.getExpiresAt() != null && jwt.getAudience() != null
                            && jwt.getAudience().contains(properties.audience())) {
                        return OAuth2TokenValidatorResult.success();
                    }
                    return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
                }));
        return decoder;
    }
}
