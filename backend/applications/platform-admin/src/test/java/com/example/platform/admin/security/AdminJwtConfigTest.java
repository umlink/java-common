package com.example.platform.admin.security;

import java.time.Duration;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AdminJwtConfigTest {
    @Test
    void enabledModuleBindsItsDecoderSettings() {
        try (var context = contextWithAudience("agents")) {
            context.refresh();
            assertEquals("agents", context.getBean(AdminJwtProperties.class).audience());
            assertNotNull(context.getBean(JwtDecoder.class));
        }
    }

    @Test
    void enabledModuleRejectsBlankAudienceAtStartup() {
        try (var context = contextWithAudience(" ")) {
            var error = assertThrows(BeansException.class, context::refresh);
            assertEquals("admin.security.audience is required", error.getMostSpecificCause().getMessage());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://issuer.example.test/keys", "http://localhost/keys",
            "http://127.0.0.1.example.test/keys", "ftp://127.0.0.1/keys", "https:///keys",
            "https://user:password@issuer.example.test/keys", "https://issuer.example.test/keys#fragment",
            "https://issuer.example.test:65536/keys", "https://invalid host/keys"})
    void rejectsInvalidKeyEndpointsWithoutEchoingTheSetting(String uri) {
        var error = assertThrows(IllegalArgumentException.class,
                () -> new AdminJwtProperties("https://issuer.example.test", "agents", uri, true,
                        Duration.ofSeconds(2), Duration.ofSeconds(3)));
        assertEquals("admin.security.jwk-set-uri must be an HTTPS URL", error.getMessage());
        assertNull(error.getCause());
    }

    @Test
    void evenLoopbackRequiresHttpsByDefault() {
        assertThrows(IllegalArgumentException.class, () -> new AdminJwtProperties(
                "https://issuer.example.test", "agents", "http://127.0.0.1:8888/keys", false,
                Duration.ofSeconds(2), Duration.ofSeconds(3)));
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, 0, 2147483648L})
    void rejectsUnboundedOrOverflowingTimeouts(long millis) {
        assertThrows(IllegalArgumentException.class, () -> new AdminJwtProperties(
                "https://issuer.example.test", "agents", "https://issuer.example.test/keys", false,
                Duration.ofSeconds(2), Duration.ofMillis(millis)));
    }

    private static AnnotationConfigApplicationContext contextWithAudience(String audience) {
        var context = new AnnotationConfigApplicationContext();
        context.getEnvironment().setActiveProfiles("admin-business");
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("settings", Map.of(
                "admin.security.issuer", "https://issuer.example.test", "admin.security.audience", audience,
                "admin.security.jwk-set-uri", "https://issuer.example.test/keys")));
        context.register(AdminJwtConfig.class);
        return context;
    }
}
