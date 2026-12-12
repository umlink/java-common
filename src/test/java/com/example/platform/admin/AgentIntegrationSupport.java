package com.example.platform.admin;

import com.example.platform.PlatformWebTest;
import com.example.platform.framework.logging.ApiResultLoggingAdvice;
import java.sql.DriverManager;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@PlatformWebTest
@ActiveProfiles("agent")
@Import(TestIssuer.class)
abstract class AgentIntegrationSupport {
    static final String CREATE_AGENT = "/api/agent/admin/agents";

    @Autowired TestIssuer issuer;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate sql;
    @Autowired ObjectMapper json;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry config) throws Exception {
        String url = System.getenv("AGENT_TEST_DB_URL");
        if (url == null || !url.matches("jdbc:mysql://[^/?]+/[a-zA-Z0-9_]+_test(\\?.*)?")) {
            throw new IllegalArgumentException("AGENT_TEST_DB_URL must point to a dedicated MySQL database ending in _test");
        }
        if ("true".equalsIgnoreCase(System.getenv("CI"))) {
            try (var connection = DriverManager.getConnection(url, required("AGENT_TEST_DB_USERNAME"),
                    required("AGENT_TEST_DB_PASSWORD"))) {
                var metadata = connection.getMetaData();
                assertThat(metadata.getDatabaseProductName()).isEqualTo("MySQL");
                assertThat(metadata.getDatabaseMajorVersion()).isEqualTo(8);
                assertThat(metadata.getDatabaseMinorVersion()).as("release checks require MySQL 8.4 LTS").isEqualTo(4);
            }
        }
        config.add("spring.datasource.url", () -> url);
        config.add("spring.datasource.username", () -> required("AGENT_TEST_DB_USERNAME"));
        config.add("spring.datasource.password", () -> required("AGENT_TEST_DB_PASSWORD"));
    }

    static String required(String variable) {
        String value = System.getenv(variable);
        if (value == null) {
            throw new IllegalArgumentException("Set " + variable + " for the dedicated integration database");
        }
        return value;
    }

    MvcResult create(String key, String name, String token) throws Exception {
        return createAt(CREATE_AGENT, key, name, token);
    }

    MvcResult createAt(String path, String key, String name, String token) throws Exception {
        var request = post(path).contentType("application/json")
                .header("Idempotency-Key", key).content(json.writeValueAsString(Map.of("name", name)));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mvc.perform(request).andReturn();
    }

    String assertResult(MvcResult result, int status, String code) throws Exception {
        var response = result.getResponse();
        assertThat(response.getStatus()).isEqualTo(status);
        var body = json.readTree(response.getContentAsByteArray());
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("code", "message", "data", "traceId");
        if (status >= 400) {
            assertThat(body.path("data").isNull()).isTrue();
        } else {
            assertThat(body.path("data").propertyNames()).containsExactly("id");
        }
        assertThat(body.path("code").asString()).isEqualTo(code);
        assertThat(result.getRequest().getAttribute(ApiResultLoggingAdvice.RESULT_CODE_ATTRIBUTE)).isEqualTo(code);
        String traceId = response.getHeader("X-Trace-Id");
        assertThat(traceId).matches("[0-9a-f]{32}").isNotEqualTo("0".repeat(32));
        assertThat(body.path("traceId").asString()).isEqualTo(traceId);
        return body.path("data").path("id").asString("");
    }

    int rowCount(String key) {
        return sql.queryForObject("SELECT COUNT(*) FROM agent WHERE creation_key = ?", Integer.class, key);
    }
}
