package com.example.platform.admin.config;

import com.example.platform.agent.AgentModule;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.BeansException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AgentJwtConfigTest {
    @ParameterizedTest
    @ValueSource(strings = {"https://issuer.example.test/keys", "http://127.0.0.1:49152/keys"})
    void enabledModuleBindsItsDecoderSettings(String jwkSetUri) {
        try (var context = contextWithSettings("agents", jwkSetUri)) {
            context.refresh();
            assertEquals("agents", context.getBean(AgentJwtProperties.class).audience());
            assertEquals(jwkSetUri, context.getBean(AgentJwtProperties.class).jwkSetUri());
            assertNotNull(context.getBean(JwtDecoder.class));
        }
    }

    @Test
    void enabledModuleRejectsBlankAudienceAtStartup() {
        try (var context = contextWithSettings(" ", "https://issuer.example.test/keys")) {
            var error = assertThrows(BeansException.class, context::refresh);
            assertEquals("agent.security.audience is required", error.getMostSpecificCause().getMessage());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://issuer.example.test/keys", "http://127.0.0.1.example.test:49152/keys", "http://127.0.0.1/keys",
            "https:///keys", "https://user:secret@issuer.example.test/keys", "https://bad host/keys",
            "https://issuer.example.test:65536/keys", "https://issuer.example.test/keys#fragment"
    })
    void rejectsInvalidJwksAtStartupWithoutEchoingTheUrl(String jwkSetUri) {
        try (var context = contextWithSettings("agents", jwkSetUri)) {
            var error = assertThrows(BeansException.class, context::refresh);
            assertEquals("agent.security.jwk-set-uri must be an HTTPS endpoint",
                    error.getMostSpecificCause().getMessage());
        }
    }

    private static AnnotationConfigApplicationContext contextWithSettings(String audience, String jwkSetUri) {
        var context = new AnnotationConfigApplicationContext();
        context.getEnvironment().setActiveProfiles(AgentModule.PROFILE);
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("settings", Map.of(
                "agent.security.issuer", "https://issuer.example.test", "agent.security.audience", audience,
                "agent.security.jwk-set-uri", jwkSetUri)));
        context.register(AgentJwtConfig.class);
        return context;
    }
}
