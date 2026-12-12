package com.example.platform.admin.config;

import com.example.platform.agent.AgentModule;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeansException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AgentJwtConfigTest {
    @Test
    void rejectsInsecureRemoteJwksButAllowsLoopbackFixtures() {
        var config = new AgentJwtConfig();
        assertThrows(IllegalArgumentException.class, () -> config.agentJwtDecoder(
                new AgentJwtProperties("issuer", "agents", "http://issuer.example.test/keys")));
        assertNotNull(config.agentJwtDecoder(new AgentJwtProperties("issuer", "agents", "http://127.0.0.1/keys")));
    }

    @Test
    void enabledModuleBindsItsDecoderSettings() {
        try (var context = contextWithAudience("agents")) {
            context.refresh();
            assertEquals("agents", context.getBean(AgentJwtProperties.class).audience());
            assertNotNull(context.getBean(JwtDecoder.class));
        }
    }

    @Test
    void enabledModuleRejectsBlankAudienceAtStartup() {
        try (var context = contextWithAudience(" ")) {
            var error = assertThrows(BeansException.class, context::refresh);
            assertEquals("agent.security.audience is required", error.getMostSpecificCause().getMessage());
        }
    }

    private static AnnotationConfigApplicationContext contextWithAudience(String audience) {
        var context = new AnnotationConfigApplicationContext();
        context.getEnvironment().setActiveProfiles(AgentModule.PROFILE);
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("settings", Map.of(
                "agent.security.issuer", "https://issuer.example.test", "agent.security.audience", audience,
                "agent.security.jwk-set-uri", "https://issuer.example.test/keys")));
        context.register(AgentJwtConfig.class);
        return context;
    }
}
