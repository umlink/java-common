package com.example.platform.framework.security;

import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import jakarta.servlet.DispatcherType;
import java.net.URI;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@SecurityScheme(name = ApiSecurityConfig.BEARER_AUTH, type = SecuritySchemeType.HTTP, scheme = "bearer", bearerFormat = "JWT")
public class ApiSecurityConfig {
    public static final String BEARER_AUTH = "bearerAuth";

    public static NimbusJwtDecoder externalDecoder(String url) {
        if (url == null || url.isBlank()) throw new IllegalArgumentException("JWKS URL is required for external auth");
        URI uri = URI.create(url);
        boolean local = "127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost());
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null
                || !("https".equals(uri.getScheme()) || local && "http".equals(uri.getScheme()))) {
            throw new IllegalArgumentException("JWKS URL must be HTTPS except for loopback tests");
        }
        return NimbusJwtDecoder.withJwkSetUri(url).jwsAlgorithm(SignatureAlgorithm.RS256).build();
    }

    public static HttpSecurity stateless(HttpSecurity http, BearerErrorHandler errors) {
        return http.csrf(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(ex -> ex.authenticationEntryPoint(errors).accessDeniedHandler(errors));
    }

    @Bean
    @Order(Ordered.LOWEST_PRECEDENCE)
    SecurityFilterChain fallbackSecurity(HttpSecurity http, BearerErrorHandler errors, Environment environment) {
        boolean apiDocsEnabled = environment.matchesProfiles("docs")
                && environment.getProperty("springdoc.api-docs.enabled", boolean.class, false);
        boolean swaggerUiEnabled = apiDocsEnabled
                && environment.getProperty("springdoc.swagger-ui.enabled", boolean.class, false);
        return stateless(http, errors)
                .authorizeHttpRequests(routes -> {
                    routes.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll();
                    if (apiDocsEnabled) {
                        routes.requestMatchers(HttpMethod.GET, "/v3/api-docs", "/v3/api-docs.yaml").permitAll();
                    }
                    if (swaggerUiEnabled) {
                        routes.requestMatchers(HttpMethod.GET, "/v3/api-docs/swagger-config",
                                "/swagger-ui.html", "/swagger-ui/**").permitAll();
                    }
                    routes.requestMatchers(HttpMethod.GET, "/actuator/health",
                            "/actuator/health/liveness", "/actuator/health/readiness").permitAll()
                            .anyRequest().denyAll();
                })
                .build();
    }
}
