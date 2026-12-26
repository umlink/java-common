package com.example.platform.modules.agentdemo;

import com.example.platform.PlatformWebTest;
import com.example.platform.common.web.ApiResponse;
import com.example.platform.modules.agentdemo.domain.AgentCreationKey;
import com.example.platform.modules.agentdemo.domain.AgentName;
import com.example.platform.modules.agentdemo.service.AgentCreationService;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.verifyNoInteractions;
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
    private static final String ISSUER = "https://issuer.example.test";

    @MockitoBean(name = "adminJwtDecoder")
    private JwtDecoder decoder;

    @MockitoBean
    private AgentCreationService service;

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
        assertThat(parameters.at("/0/schema/minLength").asInt()).isOne();
        assertThat(parameters.at("/0/schema/maxLength").asInt()).isEqualTo(100);
        assertThat(parameters.at("/0/schema/pattern").asString()).isEqualTo("^[a-zA-Z0-9._:-]{1,100}$");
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

    @ParameterizedTest
    @ValueSource(strings = {"application/json;charset=GBK", "application/json;q=0, */*",
            "application/json;profile=alpha, application/json;q=0"})
    void checksAuthorizationThenRepresentationBeforeReadingTheBody(String accept, @Autowired MockMvc mvc)
            throws Exception {
        mvc.perform(post(CREATE_PATH).accept(accept)).andExpect(status().isUnauthorized());
        authorizeWriter();
        var response = mvc.perform(post(CREATE_PATH).header("Authorization", "Bearer private-token")
                        .header("Idempotency-Key", "unused").contentType("application/json").content("{").accept(accept))
                .andExpect(status().isNotAcceptable()).andReturn().getResponse();
        assertThat(response.getContentAsByteArray()).isEmpty();
        assertThat(response.getHeader(ApiResponse.TRACE_HEADER)).matches("[0-9a-f]{32}");
        verifyNoInteractions(service);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void failureLogKeepsTraceAndStackWithoutExceptionMessages(CapturedOutput output, @Autowired MockMvc mvc)
            throws Exception {
        authorizeWriter();
        when(service.create(ISSUER, "owner", new AgentCreationKey("private-key"), new AgentName("private-name")))
                .thenThrow(new IllegalStateException("private-payload", new SQLException("private-credential")));
        var result = mvc.perform(post(CREATE_PATH).header("Authorization", "Bearer private-token")
                        .header("Idempotency-Key", "private-key").contentType("application/json")
                        .content("{\"name\":\"private-name\"}"))
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andReturn();
        String trace = result.getResponse().getHeader(ApiResponse.TRACE_HEADER);
        assertThat(trace).matches("[0-9a-f]{32}");
        jsonPath("$.traceId").value(trace).match(result);
        assertThat(output.getAll().lines().filter(line -> line.contains(trace) && line.contains("Business request failed")))
                .singleElement().asString().contains("java.sql.SQLException", "stack_trace", "AgentDocsTest");
        assertThat(output.getAll()).doesNotContain("private-payload", "private-credential", "private-name",
                "private-key", "private-token");
    }

    private void authorizeWriter() {
        when(decoder.decode("private-token")).thenReturn(Jwt.withTokenValue("private-token")
                .header("alg", "RS256").issuer(ISSUER).subject("owner").claim("scope", "agent.write").build());
    }

    private static JsonNode resolveSchema(JsonNode spec, JsonNode schema) {
        return schema.has("$ref") ? spec.at(schema.path("$ref").asString().substring(1)) : schema;
    }
}
