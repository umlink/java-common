package com.example.platform.admin.config;

import com.example.platform.admin.controller.AgentRoutes;
import com.example.platform.agent.AgentModule;
import com.example.platform.common.web.ApiPaths;
import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.framework.security.BearerErrorHandler;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@Profile(AgentModule.PROFILE)
class AgentSecurityConfig {
    @Bean
    @Order(1)
    SecurityFilterChain agentSecurity(HttpSecurity http, @Qualifier("agentJwtDecoder") JwtDecoder decoder,
                                      BearerErrorHandler errors, @Value(ApiPaths.ROOT) String root,
                                      @Value(AgentRoutes.SEGMENT) String segment,
                                      @Value(AgentRoutes.ADMIN_AGENTS) String path) {
        if (!root.matches("(/[a-z0-9-]+)+") || !segment.matches("[a-z0-9-]+")) {
            throw new IllegalArgumentException("Use literal path segments for platform.api.prefix and platform.api.modules.agent");
        }
        ApiSecurityConfig.stateless(http, errors)
                .securityMatcher(path)
                // Authorize the creation path first, then let MVC resolve the HTTP method.
                .authorizeHttpRequests(routes -> routes.anyRequest().hasAuthority("SCOPE_agent.write"))
                .oauth2ResourceServer(oauth -> oauth.authenticationEntryPoint(errors)
                        .accessDeniedHandler(errors)
                        .withObjectPostProcessor(bearerFailures(errors))
                        .jwt(jwt -> jwt.decoder(decoder)));
        return http.build();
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
}
