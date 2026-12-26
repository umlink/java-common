package com.example.platform.modules.transactiondemo.web.admin.security;

import com.example.platform.common.web.ApiPaths;
import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.framework.security.BearerErrorHandler;
import com.example.platform.modules.transactiondemo.TransactionDemoModule;
import com.example.platform.modules.transactiondemo.web.admin.OrderRoutes;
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

@Configuration(value = "transactionDemoSecurityConfig", proxyBeanMethods = false)
@Profile(TransactionDemoModule.PROFILE)
class OrderSecurityConfig {
    @Bean
    @Order(3)
    SecurityFilterChain transactionDemoSecurity(HttpSecurity http, @Qualifier("adminJwtDecoder") JwtDecoder decoder,
            BearerErrorHandler errors, @Value(ApiPaths.ROOT) String root, @Value(OrderRoutes.SEGMENT) String segment,
            @Value(OrderRoutes.ORDERS) String path) {
        ApiPaths.requireLiteral(root, segment);
        return ApiSecurityConfig.bearer(http, errors, decoder)
                .securityMatcher(path, path + "/**")
                .authorizeHttpRequests(routes -> routes
                        .requestMatchers(HttpMethod.POST, path, path + OrderRoutes.CANCEL, path + OrderRoutes.COMPLETE)
                        .hasAuthority("SCOPE_order.write")
                        .anyRequest().denyAll())
                .build();
    }
}
