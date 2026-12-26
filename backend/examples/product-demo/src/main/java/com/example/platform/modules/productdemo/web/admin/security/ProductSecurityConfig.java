package com.example.platform.modules.productdemo.web.admin.security;

import com.example.platform.common.web.ApiPaths;
import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.framework.security.BearerErrorHandler;
import com.example.platform.modules.productdemo.ProductDemoModule;
import com.example.platform.modules.productdemo.web.admin.ProductRoutes;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(value = "productDemoSecurityConfig", proxyBeanMethods = false)
@Profile(ProductDemoModule.PROFILE)
class ProductSecurityConfig {
    @Bean
    @Order(2)
    SecurityFilterChain productDemoSecurity(HttpSecurity http, @Qualifier("adminJwtDecoder") JwtDecoder decoder,
            BearerErrorHandler errors, @Value(ApiPaths.ROOT) String root, @Value(ProductRoutes.SEGMENT) String segment,
            @Value(ProductRoutes.PRODUCTS) String path) {
        ApiPaths.requireLiteral(root, segment);
        return ApiSecurityConfig.bearer(http, errors, decoder)
                .securityMatcher(path, path + "/**")
                .authorizeHttpRequests(routes -> routes
                        .requestMatchers(HttpMethod.GET, path, path + ProductRoutes.ITEM).hasAuthority("SCOPE_product.read")
                        .requestMatchers(HttpMethod.HEAD, path, path + ProductRoutes.ITEM).hasAuthority("SCOPE_product.read")
                        .requestMatchers(HttpMethod.POST, path + ProductRoutes.ITEM, path + ProductRoutes.UPDATE,
                                path + ProductRoutes.DELETE).hasAuthority("SCOPE_product.write")
                        .anyRequest().denyAll())
                .build();
    }
}
