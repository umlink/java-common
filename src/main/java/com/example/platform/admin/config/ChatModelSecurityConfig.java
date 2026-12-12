package com.example.platform.admin.config;

import com.example.platform.admin.controller.ChatModelController;
import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.framework.security.BearerErrorHandler;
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
@Profile("chat & (agent | h5-auth)")
class ChatModelSecurityConfig {
    @Bean
    @Order(5)
    SecurityFilterChain chatModelAdmin(HttpSecurity http, BearerErrorHandler errors,
            @Qualifier("agentJwtDecoder") JwtDecoder decoder, @Value(ChatModelController.ROOT) String root) {
        return ApiSecurityConfig.stateless(http, errors).securityMatcher(root, root + "/**")
                .authorizeHttpRequests(r -> r.anyRequest().hasAuthority("SCOPE_chat.model.write"))
                .oauth2ResourceServer(o -> o.authenticationEntryPoint(errors).accessDeniedHandler(errors)
                        .jwt(j -> j.decoder(decoder))).build();
    }
}
