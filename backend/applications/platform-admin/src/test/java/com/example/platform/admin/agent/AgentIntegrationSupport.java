package com.example.platform.admin.agent;

import com.example.platform.admin.AdminIntegrationSupport;
import com.example.platform.framework.logging.ApiResultLoggingAdvice;
import java.time.Instant;
import java.util.Map;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@ActiveProfiles("agent")
public abstract class AgentIntegrationSupport extends AdminIntegrationSupport {
    protected static final String CREATE_AGENT = "/api/agent/admin/agents";

    protected String writer(String subject) throws Exception {
        return token(subject, "agent.write", ISSUER, AUDIENCE, Instant.now().plusSeconds(300), rsa);
    }

    protected MvcResult create(String key, String name, String token) throws Exception {
        return createAt(CREATE_AGENT, key, name, token);
    }

    protected MvcResult createAt(String path, String key, String name, String token) throws Exception {
        var request = post(path).contentType("application/json")
                .header("Idempotency-Key", key).content(json.writeValueAsString(Map.of("name", name)));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mvc.perform(request).andReturn();
    }

    protected String assertResult(MvcResult result, int status, String code) throws Exception {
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

    protected int rowCount(String key) {
        return sql.queryForObject("SELECT COUNT(*) FROM agent WHERE creation_key = ?", Integer.class, key);
    }
}
