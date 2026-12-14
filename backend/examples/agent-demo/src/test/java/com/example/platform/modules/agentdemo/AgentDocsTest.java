package com.example.platform.modules.agentdemo;

import com.example.platform.PlatformWebTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@PlatformWebTest(properties = {
        "platform.api.prefix=/backend", "platform.api.modules.agent=assistants",
        "spring.datasource.url=jdbc:mysql://localhost:1/test", "spring.flyway.enabled=false",
        "agent.security.issuer=https://issuer.example.test", "agent.security.audience=agent-api",
        "agent.security.jwk-set-uri=https://issuer.example.test/keys"
})
@ActiveProfiles({"docs", "agent"})
class AgentDocsTest {
    private static final String CREATE_PATH = "/backend/assistants/admin/agents";

    @MockitoBean(name = "adminJwtDecoder")
    private JwtDecoder decoder;

    @Test
    void describesTheRegisteredAgentContract(@Autowired MockMvc mvc, @Autowired ObjectMapper json) throws Exception {
        byte[] body = mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        JsonNode spec = json.readTree(body);
        JsonNode paths = spec.path("paths");
        assertThat(paths.has("/api/agent/admin/agents")).isFalse();
        JsonNode create = paths.path(CREATE_PATH).path("post");
        JsonNode parameters = create.path("parameters");
        assertThat(parameters.size()).isEqualTo(1);
        assertThat(parameters.at("/0/name").asString()).isEqualTo("Idempotency-Key");
        assertThat(parameters.at("/0/in").asString()).isEqualTo("header");
        assertThat(parameters.at("/0/required").asBoolean()).isTrue();
        assertThat(parameters.at("/0/description").asString()).contains("1 至 100", "ASCII");
        assertThat(create.at("/security/0/bearerAuth").isArray()).isTrue();
        assertThat(create.path("description").asString()).contains("agent.write");
        assertThat(spec.at("/components/securitySchemes/bearerAuth/scheme").asString()).isEqualTo("bearer");

        JsonNode request = resolveSchema(spec, create.at("/requestBody/content/application~1json/schema"));
        assertThat(request.at("/properties/name/type").asString()).isEqualTo("string");
        assertThat(request.at("/properties/name/description").asString()).contains("1 至 120", "未配对的代理码元");
        assertThat(request.path("required").values()).extracting(JsonNode::asString).contains("name");

        JsonNode responses = create.path("responses");
        JsonNode success = resolveSchema(spec, responses.at("/201/content/application~1json/schema"));
        assertThat(success.path("properties").propertyNames()).containsExactlyInAnyOrder("code", "message", "data", "traceId");
        JsonNode createdAgent = resolveSchema(spec, success.at("/properties/data"));
        assertThat(createdAgent.path("properties").propertyNames()).containsExactly("id");
        assertThat(createdAgent.at("/properties/id/type").asString()).isEqualTo("string");
        assertThat(responses.at("/401/headers/WWW-Authenticate/required").asBoolean()).isTrue();
        assertThat(responses.at("/201/headers/X-Trace-Id/required").asBoolean()).isTrue();
        assertThat(responses.has("200")).isFalse();
        assertThat(responses.at("/406/content").isMissingNode()).isTrue();
        assertThat(responses.at("/409/description").asString()).contains("IDEMPOTENCY_KEY_REUSED");
        assertThat(responses.at("/503/description").asString()).contains("SERVICE_UNAVAILABLE");
        for (String code : List.of("400", "401", "403", "409", "415", "503")) {
            JsonNode failure = resolveSchema(spec, responses.at("/" + code + "/content/application~1json/schema"));
            assertThat(failure.path("properties").propertyNames()).containsExactlyInAnyOrder("code", "message", "data", "traceId");
            assertThat(failure.at("/properties/data/type").asString()).as("HTTP %s failure data type", code)
                    .isEqualTo("null");
            assertThat(failure.path("required").values()).extracting(JsonNode::asString).contains("data");
        }
    }

    @Test
    void docsDoNotGrantBusinessPermission(@Autowired MockMvc mvc) throws Exception {
        when(decoder.decode("read-only")).thenReturn(Jwt.withTokenValue("read-only")
                .header("alg", "RS256").subject("reader").claim("scope", "agent.read").build());
        mvc.perform(post(CREATE_PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.data").value(nullValue()));
        mvc.perform(post(CREATE_PATH).header("Authorization", "Bearer read-only"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data").value(nullValue()));
    }

    private static JsonNode resolveSchema(JsonNode spec, JsonNode schema) {
        return schema.has("$ref") ? spec.at(schema.path("$ref").asString().substring(1)) : schema;
    }
}
