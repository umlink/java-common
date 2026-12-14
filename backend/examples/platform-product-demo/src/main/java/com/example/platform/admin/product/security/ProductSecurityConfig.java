package com.example.platform.admin.product.security;

import com.example.platform.admin.product.ProductRoutes;
import com.example.platform.common.web.ApiPaths;
import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.framework.security.BearerErrorHandler;
import com.example.platform.product.ProductModule;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@Profile(ProductModule.PROFILE)
class ProductSecurityConfig {
    @Bean
    @Order(2)
    SecurityFilterChain productSecurity(HttpSecurity http, JwtDecoder decoder, BearerErrorHandler errors,
            @Value(ApiPaths.ROOT) String root, @Value(ProductRoutes.SEGMENT) String segment,
            @Value(ProductRoutes.PRODUCTS) String path) {
        ApiPaths.requireLiteral(root, segment);
        return ApiSecurityConfig.stateless(http, errors)
                .securityMatcher(path, path + "/**")
                .authorizeHttpRequests(routes -> routes
                        .requestMatchers(HttpMethod.GET, path, path + ProductRoutes.ITEM).hasAuthority("SCOPE_product.read")
                        .requestMatchers(HttpMethod.HEAD, path, path + ProductRoutes.ITEM).hasAuthority("SCOPE_product.read")
                        .requestMatchers(HttpMethod.POST, path + ProductRoutes.ITEM, path + ProductRoutes.UPDATE,
                                path + ProductRoutes.DELETE).hasAuthority("SCOPE_product.write")
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth -> oauth.authenticationEntryPoint(errors)
                        .accessDeniedHandler(errors).jwt(jwt -> jwt.decoder(decoder)))
                .build();
    }
}
