package com.example.platform.admin.config;

import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.framework.security.BearerErrorHandler;
import com.example.platform.user.config.H5AuthSettings;
import com.example.platform.user.config.UserRoutes;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@Profile(H5AuthSettings.PROFILE)
class H5UserSecurityConfig {
    private static final String USER_WRITE = "SCOPE_user.write";

    @Bean
    @Order(3)
    SecurityFilterChain h5UserAdmin(HttpSecurity http, BearerErrorHandler errors,
            @Qualifier("agentJwtDecoder") JwtDecoder decoder, @Value(UserRoutes.ADMIN) String path) {
        validate(path);
        return ApiSecurityConfig.stateless(http, errors).securityMatcher(path)
                .authorizeHttpRequests(r -> r.anyRequest().hasAuthority(USER_WRITE))
                .oauth2ResourceServer(o -> o.authenticationEntryPoint(errors).accessDeniedHandler(errors)
                        .jwt(j -> j.decoder(decoder))).build();
    }

    @Bean
    @Order(4)
    SecurityFilterChain h5UserAccess(HttpSecurity http, BearerErrorHandler errors, @Value(UserRoutes.H5) String root) {
        validate(root);
        return ApiSecurityConfig.stateless(http, errors)
                .securityMatcher(root + "/login", root + "/session", root + "/logout")
                .authorizeHttpRequests(r -> r.anyRequest().permitAll()).build();
    }

    private static void validate(String path) {
        if (!path.matches("(/[a-z0-9-]+)+")) throw new IllegalArgumentException("User routes require literal paths");
    }
}
