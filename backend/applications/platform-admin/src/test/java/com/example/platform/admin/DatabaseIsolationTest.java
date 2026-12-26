package com.example.platform.admin;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

class DatabaseIsolationTest {
    @TestConfiguration(proxyBeanMethods = false)
    static class EmptyApplication {}

    @Test
    void testBootstrappingDiscardsDeploymentSettingsBeforeReadingJsonOrConfiguration() {
        var environment = new StandardEnvironment();
        var sources = environment.getPropertySources();
        String jvm = StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME;
        String os = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
        sources.replace(jvm, new MapPropertySource(jvm, Map.of(
                "spring.datasource.hikari.jdbc-url", "jdbc:mysql://localhost:1/other",
                "spring.flyway.url", "jdbc:mysql://localhost:1/other",
                "spring.application.json", "{\"spring.flyway.schemas\":\"other\"}",
                "spring.config.additional-location", "file:missing-deployment.yml")));
        sources.replace(os, new MapPropertySource(os, Map.of("spring.datasource.url", "jdbc:mysql://localhost:1/other")));

        var application = new SpringApplication(EmptyApplication.class);
        application.setEnvironment(environment);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setRegisterShutdownHook(false);
        try (var context = application.run("--spring.config.location=classpath:/")) {
            for (String key : new String[]{"spring.datasource.url", "spring.datasource.hikari.jdbc-url",
                    "spring.flyway.url", "spring.flyway.schemas"}) {
                assertThat(context.getEnvironment().getProperty(key)).as(key).isNull();
            }
        }
    }
}
