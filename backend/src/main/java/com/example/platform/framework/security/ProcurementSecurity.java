package com.example.platform.framework.security;

import com.example.platform.common.web.ApiPaths;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

import static com.example.platform.common.web.ProcurementPaths.CHAT;
import static com.example.platform.common.web.ProcurementPaths.INVENTORY;
import static com.example.platform.common.web.ProcurementPaths.PURCHASE;

@Configuration(proxyBeanMethods = false)
@Profile("procurement")
class ProcurementSecurity {
    private static final String ACCESS = "SCOPE_procurement.demo";

    @Bean
    @Order(10)
    SecurityFilterChain procurementWeb(HttpSecurity http, JwtDecoder decoder, BearerErrorHandler errors,
            @Value(ApiPaths.ROOT) String root, @Value(INVENTORY) String inventory,
            @Value(PURCHASE) String orders, @Value(CHAT) String chat) {
        ApiPaths.requireLiteral(root, "inventory");
        return ApiSecurityConfig.bearer(http, errors, decoder)
                .securityMatcher(inventory + "/**", orders, orders + "/**", chat, chat + "/**")
                .authorizeHttpRequests(routes -> routes
                        .requestMatchers(HttpMethod.GET, inventory + "/overview", inventory + "/products",
                                inventory + "/products/*", inventory + "/replenishment", orders, orders + "/*")
                        .hasAuthority(ACCESS)
                        .requestMatchers(HttpMethod.POST, chat, chat + "/clear", chat + "/stop", orders,
                                orders + "/*/cancel", orders + "/*/receive").hasAuthority(ACCESS)
                        .anyRequest().denyAll())
                .build();
    }
}
