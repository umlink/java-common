package com.example.platform.modules.agentdemo;

import com.example.platform.PlatformWebTest;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.StandardEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

@PlatformWebTest
class DatabaseIsolationTest {
    @Test
    void contextUsesOnlyClasspathConfigAndTestSettings(@Autowired ConfigurableEnvironment environment) {
        assertThat(environment.getProperty("spring.config.location")).isEqualTo("classpath:/");
        var sources = environment.getPropertySources();
        assertThat(sources.contains(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME)).isFalse();
        assertThat(sources.contains(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME)).isFalse();
    }

    @Test
    void packagedJarReceivesOnlyTestSettingsAndOsPaths() {
        var inherited = new HashMap<>(Map.of("TMP", "temp", "SPRING_DATASOURCE_URL", "external",
                "SPRING_FLYWAY_URL", "external", "JAVA_TOOL_OPTIONS", "-Dspring.datasource.url=external"));

        PackagedPlatformServer.configureEnvironment(inherited, Map.of("AGENT_DB_URL", "test"));

        assertThat(inherited).containsExactlyInAnyOrderEntriesOf(Map.of("TMP", "temp", "AGENT_DB_URL", "test"));
    }
}
