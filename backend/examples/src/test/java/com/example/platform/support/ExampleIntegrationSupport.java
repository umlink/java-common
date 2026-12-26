package com.example.platform.support;

import com.example.platform.PlatformWebTest;
import com.example.platform.infrastructure.examples.ExampleDatabaseConfig;
import java.sql.DriverManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

@PlatformWebTest
@Import(TestIssuer.class)
public abstract class ExampleIntegrationSupport {
    @Autowired protected TestIssuer issuer;
    @Autowired protected MockMvc mvc;
    @Autowired protected JdbcTemplate sql;
    @Autowired protected ObjectMapper json;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry config) throws Exception {
        String url = databaseUrl();
        config.add("AGENT_DB_URL", () -> url);
        config.add("DEMO_DB_URL", () -> url);
        config.add("spring.datasource.url", () -> url);
        config.add("spring.datasource.username", () -> required("AGENT_TEST_DB_USERNAME"));
        config.add("spring.datasource.password", () -> required("AGENT_TEST_DB_PASSWORD"));
    }

    public static String databaseUrl() throws Exception {
        String url = System.getenv("AGENT_TEST_DB_URL");
        validateTestUrl(url);
        if ("true".equalsIgnoreCase(System.getenv("CI"))) {
            try (var connection = DriverManager.getConnection(url, required("AGENT_TEST_DB_USERNAME"),
                    required("AGENT_TEST_DB_PASSWORD"))) {
                var metadata = connection.getMetaData();
                assertThat(metadata.getDatabaseProductName()).isEqualTo("MySQL");
                assertThat(metadata.getDatabaseMajorVersion()).isEqualTo(8);
                assertThat(metadata.getDatabaseMinorVersion()).as("release checks require MySQL 8.4 LTS").isEqualTo(4);
            }
        }
        return url;
    }

    static void validateTestUrl(String url) {
        if (url == null || !url.matches("jdbc:mysql://[^/?]+/[a-zA-Z0-9_]+_test(\\?.*)?")) {
            throw new IllegalArgumentException("AGENT_TEST_DB_URL must point to a dedicated MySQL database ending in _test");
        }
        ExampleDatabaseConfig.requireDatabasePath(url);
    }

    public static String required(String variable) {
        String value = System.getenv(variable);
        if (value == null) {
            throw new IllegalArgumentException("Set " + variable + " for the dedicated integration database");
        }
        return value;
    }

    protected String issue(String subject, String scope) throws Exception {
        return issuer.token(subject, scope, TestIssuer.ISSUER, TestIssuer.AUDIENCE, java.time.Instant.now().plusSeconds(300));
    }
}
