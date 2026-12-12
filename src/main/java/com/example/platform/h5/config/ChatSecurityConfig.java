package com.example.platform.h5.config;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.common.web.ApiPaths;
import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.framework.security.BearerErrorHandler;
import com.example.platform.h5.controller.ChatRoutes;
import com.example.platform.user.config.H5TokenIssuer;
import org.springframework.beans.factory.ObjectProvider;
import java.net.URI;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@Profile(ChatSettings.PROFILE)
@EnableConfigurationProperties(ChatSecurityConfig.JwtSettings.class)
public class ChatSecurityConfig {
    @Bean
    @Order(2)
    SecurityFilterChain chatSecurity(HttpSecurity http, BearerErrorHandler errors, JwtSettings jwt,
                                     @Value(ApiPaths.ROOT) String prefix, @Value(ChatRoutes.SEGMENT) String segment,
                                     @Value(ChatRoutes.ROOT) String root, ObjectProvider<H5TokenIssuer> localAuth) throws Exception {
        if (!prefix.matches("(/[a-z0-9-]+)+") || !segment.matches("[a-z0-9-]+")) {
            throw new IllegalArgumentException("Chat API uses literal path segments");
        }
        H5TokenIssuer local = localAuth.getIfAvailable();
        var decoder = local == null
                ? externalDecoder(jwt.jwkSetUri())
                : NimbusJwtDecoder.withPublicKey(local.publicKeyFor(jwt.issuer(), jwt.audience())).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(jwt.issuer()),
                token -> token.getSubject() != null && !token.getSubject().isBlank() && token.getSubject().length() <= 255
                        && token.getExpiresAt() != null && token.getExpiresAt().isAfter(Instant.now())
                        && token.getAudience() != null
                        && token.getAudience().contains(jwt.audience())
                        ? OAuth2TokenValidatorResult.success()
                        : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"))));
        return ApiSecurityConfig.stateless(http, errors)
                .securityMatcher(root, root + "/**")
                .authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
                .oauth2ResourceServer(oauth -> oauth.authenticationEntryPoint(errors).accessDeniedHandler(errors)
                        .jwt(j -> j.decoder(decoder)))
                .build();
    }

    private static NimbusJwtDecoder externalDecoder(String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("Chat JWKS URL is required for external auth");
        }
        URI uri = URI.create(url);
        boolean local = "127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost());
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null
                || !("https".equals(uri.getScheme()) || local && "http".equals(uri.getScheme()))) {
            throw new IllegalArgumentException("Chat JWKS URL must be HTTPS except for loopback tests");
        }
        return NimbusJwtDecoder.withJwkSetUri(url).jwsAlgorithm(SignatureAlgorithm.RS256).build();
    }

    @ConfigurationProperties("chat.security")
    public record JwtSettings(String issuer, String audience, String jwkSetUri) {
        public JwtSettings {
            if (issuer == null || issuer.isBlank() || audience == null || audience.isBlank()) {
                throw new IllegalArgumentException("Chat issuer and audience are required");
            }
        }
    }
}
