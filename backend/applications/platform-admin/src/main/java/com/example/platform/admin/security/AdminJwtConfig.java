package com.example.platform.admin.security;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.client.RestTemplate;

@Configuration(proxyBeanMethods = false)
@Profile("admin-business")
@EnableConfigurationProperties(AdminJwtProperties.class)
class AdminJwtConfig {
    private static final int MAX_SUBJECT_LENGTH = 255;

    @Bean
    JwtDecoder adminJwtDecoder(AdminJwtProperties properties) {
        var client = new SimpleClientHttpRequestFactory();
        client.setConnectTimeout(properties.connectTimeout());
        client.setReadTimeout(properties.readTimeout());
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(properties.jwkSetUri())
                .restOperations(new RestTemplate(client))
                .jwsAlgorithm(SignatureAlgorithm.RS256).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(properties.issuer()),
                jwt -> validateClaims(jwt, properties.audience())));
        return decoder;
    }

    private static OAuth2TokenValidatorResult validateClaims(Jwt jwt, String audience) {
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
