package com.example.platform.framework.security;

import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@SecurityScheme(name = ApiSecurityConfig.BEARER_AUTH, type = SecuritySchemeType.HTTP,
        scheme = "bearer", bearerFormat = "JWT")
public class ApiSecurityConfig {
    public static final String BEARER_AUTH = "bearerAuth";

    public static HttpSecurity stateless(HttpSecurity http, BearerErrorHandler errors) {
        return http.csrf(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(ex -> ex.authenticationEntryPoint(errors).accessDeniedHandler(errors));
    }

    public static HttpSecurity bearer(HttpSecurity http, BearerErrorHandler errors, JwtDecoder decoder) {
        return stateless(http, errors).oauth2ResourceServer(oauth -> oauth.authenticationEntryPoint(errors)
                .accessDeniedHandler(errors)
                .withObjectPostProcessor(bearerFailures(errors))
                .jwt(jwt -> jwt.decoder(decoder)));
    }

    private static ObjectPostProcessor<BearerTokenAuthenticationFilter> bearerFailures(BearerErrorHandler errors) {
        return new ObjectPostProcessor<>() {
            @Override
            public <T extends BearerTokenAuthenticationFilter> T postProcess(T filter) {
                // The default failure handler rethrows service outages before the entry point can respond.
                filter.setAuthenticationFailureHandler(errors::commence);
                return filter;
            }
        };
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
