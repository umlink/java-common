package com.example.platform.modules.agentdemo;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class AgentCreationIT extends AgentIntegrationSupport {
    @Test
    void replayAfterRenameReturnsOriginalIdAndRejectsDifferentInput() throws Exception {
        String key = UUID.randomUUID().toString();
        String access = issuer.writer("owner");
        var first = create(key, " Agent One ", access);
        String id = assertResult(first, 201, "OK");
        assertThat(id).isNotBlank();
        sql.update("UPDATE agent SET display_name = ? WHERE id = ?", "Renamed", id);
        var replay = create(key, "Agent One", access);
        assertThat(assertResult(replay, 201, "OK")).isEqualTo(id);
        assertThat(replay.getResponse().getHeader("X-Trace-Id")).isNotEqualTo(first.getResponse().getHeader("X-Trace-Id"));
        assertResult(create(key, "Other", access), 409, "IDEMPOTENCY_KEY_REUSED");
        assertThat(sql.queryForObject("SELECT display_name FROM agent WHERE id = ?", String.class, id)).isEqualTo("Renamed");
        assertThat(assertResult(create(key, "Other", issuer.writer("second-owner")), 201, "OK")).isNotEqualTo(id);
    }

    @Test
    void retiredAdminPathDoesNotCreateAnAgent() throws Exception {
        String key = UUID.randomUUID().toString();
        assertResult(createAt("/api/admin/agents", key, "Retired route", issuer.writer("owner")), 401, "UNAUTHENTICATED");
        assertThat(rowCount(key)).isZero();
    }

    @Test
    void unsupportedRequestContentTypeIsRejectedBeforeWriting() throws Exception {
        String key = UUID.randomUUID().toString();
        var result = mvc.perform(post(CREATE_AGENT).contentType("text/plain").accept("application/json")
                .header("Authorization", "Bearer " + issuer.writer("unsupported-media-owner"))
                .header("Idempotency-Key", key).content("{\"name\":\"Agent\"}")).andReturn();

        assertResult(result, 415, "UNSUPPORTED_MEDIA_TYPE");
        assertThat(rowCount(key)).isZero();
    }

    @Test
    void replaysTheCanonicalNameAtTheStorageLimit() throws Exception {
        String key = UUID.randomUUID().toString();
        String token = issuer.writer("unicode-owner");
        String limit = "🤖".repeat(120);
        assertResult(create(key, limit + "x", token), 400, "VALIDATION_FAILED");
        assertThat(rowCount(key)).isZero();

        String id = assertResult(create(key, " " + limit + " ", token), 201, "OK");
        assertThat(assertResult(create(key, limit, token), 201, "OK")).isEqualTo(id);
        assertThat(sql.queryForObject("SELECT creation_name FROM agent WHERE id = ?", String.class, id))
                .isEqualTo(limit);
    }

    @Test
    void enforcesIdempotencyKeyFormatBeforeWriting() throws Exception {
        String token = issuer.writer("key-boundary");
        String prefix = UUID.randomUUID() + "._:-";
        String key = prefix + "x".repeat(100 - prefix.length());
        assertResult(create(key, "123", token), 201, "OK");
        assertThat(rowCount(key)).isOne();

        for (String invalid : List.of(key + "x", UUID.randomUUID() + "/")) {
            var rejected = create(invalid, "123", token);
            assertResult(rejected, 400, "VALIDATION_FAILED");
            assertThat(json.readTree(rejected.getResponse().getContentAsByteArray()).path("message").asString())
                    .isEqualTo("Idempotency-Key 应为 1 至 100 个字母、数字、点、下划线、冒号或连字符");
            assertThat(rowCount(invalid)).isZero();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"123", "1.5", "true", "null", "[]", "{}", "\" \"", "\"a\\nb\"", "\"\\uD800\"", "\"\\uDC00\""})
    void rejectsInvalidNamesWithoutWriting(String jsonName) throws Exception {
        String key = UUID.randomUUID().toString();
        var result = mvc.perform(post(CREATE_AGENT).contentType("application/json")
                .header("Authorization", "Bearer " + issuer.writer("invalid-name"))
                .header("Idempotency-Key", key)
                .content("{\"name\":" + jsonName + "}")).andReturn();

        assertResult(result, 400, "VALIDATION_FAILED");
        assertThat(rowCount(key)).isZero();
    }

    @Test
    void duplicateJsonKeysDoNotCreateAnAgent() throws Exception {
        String key = UUID.randomUUID().toString();
        var result = mvc.perform(post(CREATE_AGENT).contentType("application/json")
                .header("Authorization", "Bearer " + issuer.writer("duplicate-name"))
                .header("Idempotency-Key", key).content("{\"name\":\"first\",\"name\":\"second\"}")).andReturn();

        assertResult(result, 400, "VALIDATION_FAILED");
        assertThat(rowCount(key)).isZero();
    }

    @Test
    void malformedOrIncompleteRequestKeepsThePublicErrorContract() throws Exception {
        String access = issuer.writer("bad-input");
        var malformed = mvc.perform(post(CREATE_AGENT).contentType("application/json")
                .header("Authorization", "Bearer " + access)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .content("{")).andReturn();
        assertResult(malformed, 400, "VALIDATION_FAILED");
        var missingKey = mvc.perform(post(CREATE_AGENT).contentType("application/json")
                .header("Authorization", "Bearer " + access).content("{\"name\":\"Agent\"}")).andReturn();
        assertResult(missingKey, 400, "VALIDATION_FAILED");
        assertThat(json.readTree(missingKey.getResponse().getContentAsByteArray()).path("message").asString())
                .isEqualTo("缺少请求头 Idempotency-Key");
    }
}
