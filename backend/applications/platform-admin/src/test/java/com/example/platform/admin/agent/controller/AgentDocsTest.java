package com.example.platform.admin.agent.controller;

import com.example.platform.agent.domain.AgentName;
import com.example.platform.agent.domain.CreationKey;
import com.example.platform.agent.service.AgentCreationService;
import com.example.platform.common.web.ApiResponse;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "platform.api.prefix=/backend", "platform.api.modules.agent=assistants",
        "spring.datasource.url=jdbc:mysql://localhost:1/test", "spring.flyway.enabled=false",
        "agent.security.issuer=https://issuer.example.test", "agent.security.audience=agent-api",
        "agent.security.jwk-set-uri=https://issuer.example.test/keys"
})
@AutoConfigureMockMvc
@ActiveProfiles({"docs", "agent"})
@ExtendWith(OutputCaptureExtension.class)
class AgentDocsTest {
    private static final String CREATE_PATH = "/backend/assistants/admin/agents";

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
        assertThat(parameters.at("/0/schema/type").asString()).isEqualTo("string");
        assertThat(parameters.at("/0/schema/minLength").asInt()).isOne();
        assertThat(parameters.at("/0/schema/maxLength").asInt()).isEqualTo(100);
        assertThat(parameters.at("/0/schema/pattern").asString()).isEqualTo(CreationKey.PATTERN);
        assertThat(create.at("/security/0/bearerAuth").isArray()).isTrue();
        assertThat(create.path("description").asString()).contains("agent.write");
        assertThat(spec.at("/components/securitySchemes/bearerAuth/scheme").asString()).isEqualTo("bearer");

        JsonNode request = resolveSchema(spec, create.at("/requestBody/content/application~1json/schema"));
        assertThat(request.path("required").values()).extracting(JsonNode::asString).contains("name");
        JsonNode name = request.at("/properties/name");
        assertThat(name.path("type").asString()).isEqualTo("string");
        assertThat(name.path("description").asString()).contains("去除首尾空白后", "1 至 120 个 Unicode 码点");
        assertThat(name.has("maxLength")).as("The limit applies after trimming").isFalse();

        assertResponses(spec, create.path("responses"));
    }

    private static void assertResponses(JsonNode spec, JsonNode responses) {
        assertThat(responses.propertyNames()).containsExactlyInAnyOrder(
                "201", "400", "401", "403", "406", "409", "415", "500", "503");
        assertThat(responses.at("/400/description").asString()).contains("VALIDATION_FAILED");
        assertThat(responses.at("/401/description").asString()).contains("UNAUTHENTICATED");
        assertThat(responses.at("/503/description").asString()).contains("SERVICE_UNAVAILABLE");
        assertThat(responses.at("/503/headers/WWW-Authenticate").isMissingNode()).isTrue();
        assertThat(responses.at("/403/description").asString()).contains("FORBIDDEN");
        assertThat(responses.at("/415/description").asString()).contains("UNSUPPORTED_MEDIA_TYPE");
        for (String status : responses.propertyNames()) {
            JsonNode trace = responses.path(status).at("/headers/X-Trace-Id");
            assertThat(trace.path("required").asBoolean()).as("HTTP %s trace header", status).isTrue();
            assertThat(trace.at("/schema/type").asString()).isEqualTo("string");
        }
        JsonNode challenge = responses.at("/401/headers/WWW-Authenticate");
        assertThat(challenge.path("required").asBoolean()).isTrue();
        assertThat(challenge.at("/schema/type").asString()).isEqualTo("string");
        JsonNode success = resolveSchema(spec, responses.at("/201/content/application~1json/schema"));
        assertThat(success.path("properties").propertyNames()).containsExactlyInAnyOrder("code", "message", "data", "traceId");
        JsonNode createdAgent = resolveSchema(spec, success.at("/properties/data"));
        assertThat(createdAgent.path("properties").propertyNames()).containsExactly("id");
        assertThat(createdAgent.at("/properties/id/type").asString()).isEqualTo("string");
        assertThat(responses.has("200")).isFalse();
        assertThat(responses.has("406")).isTrue();
        assertThat(responses.at("/406/content").isMissingNode()).isTrue();
        assertThat(responses.at("/409/description").asString()).contains("IDEMPOTENCY_KEY_REUSED");
        assertThat(responses.at("/500/description").asString()).contains("INTERNAL_ERROR");
        for (String code : List.of("400", "401", "403", "409", "415", "500", "503")) {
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
                .andExpect(header().string("WWW-Authenticate", startsWith("Bearer")))
                .andExpect(jsonPath("$.data").value(nullValue()));
        mvc.perform(post(CREATE_PATH).header("Authorization", "Bearer read-only"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data").value(nullValue()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"name\":null}", "{\"name\":123}", "{\"name\":true}", "{\"name\":1.5}",
            "{\"name\":\"first\",\"name\":\"second\"}"})
    void rejectsInvalidNameBeforeCallingService(String body, @Autowired MockMvc mvc) throws Exception {
        when(decoder.decode("write")).thenReturn(Jwt.withTokenValue("write")
                .header("alg", "RS256").issuer("https://issuer.example.test").subject("owner")
                .claim("scope", "agent.write").build());
        mvc.perform(post(CREATE_PATH).header("Authorization", "Bearer write")
                        .header("Idempotency-Key", "missing-name").contentType("application/json").content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.data").value(nullValue()));
        verifyNoInteractions(service);
    }

    @Test
    void authenticatesBeforeNegotiationAndRejectsExcludedJsonBeforeWriting(@Autowired MockMvc mvc) throws Exception {
        String excluded = "application/json;q=0, */*";
        mvc.perform(post(CREATE_PATH).accept(excluded)).andExpect(status().isUnauthorized());
        when(decoder.decode("writer")).thenReturn(Jwt.withTokenValue("writer")
                .header("alg", "RS256").issuer("https://issuer.example.test").subject("owner")
                .claim("scope", "agent.write").build());
        var response = mvc.perform(post(CREATE_PATH).header("Authorization", "Bearer writer")
                        .header("Idempotency-Key", "excluded").accept(excluded)
                        .contentType("application/json").content("{\"name\":\"test\"}"))
                .andExpect(status().isNotAcceptable()).andReturn().getResponse();
        assertThat(response.getHeader(ApiResponse.TRACE_HEADER)).matches("[0-9a-f]{32}");
        assertThat(response.getContentAsByteArray()).isEmpty();
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @CsvSource({"201,OK", "500,INTERNAL_ERROR"})
    void requestLogsCorrelateWithResponsesWithoutExposingSecrets(int statusCode, String code, CapturedOutput output,
            @Autowired MockMvc mvc, @Autowired MeterRegistry metrics) throws Exception {
        String issuer = "https://issuer.example.test";
        when(decoder.decode("private-token")).thenReturn(Jwt.withTokenValue("private-token")
                .header("alg", "RS256").issuer(issuer).subject("owner").claim("scope", "agent.write").build());
        var creation = when(service.create(issuer, "owner", new CreationKey("private-key"), new AgentName("private-payload")));
        if (statusCode == 500) {
            creation.thenThrow(new IllegalStateException("INSERT INTO agent ... apiKey=private-api-secret",
                    new SQLException("password=private-password")));
        } else {
            creation.thenReturn("agent-id");
        }

        var result = mvc.perform(post(CREATE_PATH).header("Authorization", "Bearer private-token")
                        .header("Idempotency-Key", "private-key").contentType("application/json")
                        .content("{\"name\":\"private-payload\"}"))
                .andExpect(status().is(statusCode)).andExpect(jsonPath("$.code").value(code)).andReturn();
        String traceId = result.getResponse().getHeader(ApiResponse.TRACE_HEADER);
        assertThat(traceId).matches("[0-9a-f]{32}");
        jsonPath("$.traceId").value(traceId).match(result);
        assertThat(output.getAll().lines().filter(line -> line.contains(traceId)))
                .anySatisfy(line -> assertThat(line).contains("\"code\":\"" + code + "\"", "\"status\":" + statusCode,
                        "\"route\":\"" + CREATE_PATH + "\"", "\"elapsedMs\":"));
        assertThat(output.getAll()).doesNotContain("private-token", "private-payload", "private-key",
                "private-password", "private-api-secret", "INSERT INTO agent");
        if (statusCode == 500) {
            jsonPath("$.data").value(nullValue()).match(result);
            assertThat(result.getResponse().getContentAsString()).doesNotContain(
                    "SQLException", "INSERT INTO agent", "private-password", "private-api-secret", "stack_trace", "AgentDocsTest");
            assertThat(output.getAll().lines().filter(line -> line.contains(traceId) && line.contains("SQLException")))
                    .singleElement().asString().contains("AgentDocsTest.requestLogsCorrelateWithResponsesWithoutExposingSecrets");
        }
        assertThat(metrics.get("http.server.requests").tags("method", "POST", "uri", CREATE_PATH,
                "status", Integer.toString(statusCode)).timer().count()).isPositive();
    }

    private static JsonNode resolveSchema(JsonNode spec, JsonNode schema) {
        return schema.has("$ref") ? spec.at(schema.path("$ref").asString().substring(1)) : schema;
    }
}
