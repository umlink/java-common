package com.example.platform.admin.agent.controller;

import com.example.platform.admin.agent.AgentIntegrationSupport;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class AgentRequestIT extends AgentIntegrationSupport {
    @Test
    void rejectsUnpairedSurrogatesAndPreservesSupplementaryCharacters() throws Exception {
        String key = UUID.randomUUID().toString();
        String access = writer("unicode-owner");
        for (String escaped : List.of("\\ud800", "\\udc00")) {
            var result = mvc.perform(post(CREATE_AGENT).contentType("application/json")
                    .header("Authorization", "Bearer " + access).header("Idempotency-Key", key)
                    .content("{\"name\":\"" + escaped + "\"}")).andReturn();
            assertResult(result, 400, "VALIDATION_FAILED");
        }
        assertThat(rowCount(key)).isZero();
        String name = "🤖".repeat(120);
        String id = assertResult(create(key, name, access), 201, "OK");
        assertThat(sql.queryForObject("SELECT creation_name FROM agent WHERE id = ?", String.class, id))
                .isEqualTo(name);
    }

    @Test
    void validatesKeyAndNameBoundariesBeforeWriting() throws Exception {
        String subject = UUID.randomUUID().toString();
        String access = writer(subject);
        String key = UUID.randomUUID() + "._:-" + "k".repeat(60);
        assertThat(key).hasSize(100);
        for (String invalid : List.of(key + "x", key.substring(0, 99) + "/", key.substring(0, 99) + "中")) {
            var result = create(invalid, "Agent", access);
            assertResult(result, 400, "VALIDATION_FAILED");
            assertThat(json.readTree(result.getResponse().getContentAsByteArray()).path("message").asString())
                    .isEqualTo("Idempotency-Key 应为 1 至 100 个字母、数字、点、下划线、冒号或连字符");
        }
        assertResult(create(key, "Agent\nName", access), 400, "VALIDATION_FAILED");
        // Invalid keys may be unrepresentable in the ASCII column or truncated on insert.
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM agent WHERE creator_subject = ?", Integer.class, subject))
                .isZero();
        assertThat(assertResult(create(key, "Agent", access), 201, "OK")).isNotBlank();
        assertThat(rowCount(key)).isOne();
    }

    @Test
    void unsupportedRequestContentTypeIsRejectedBeforeWriting() throws Exception {
        String key = UUID.randomUUID().toString();
        var result = mvc.perform(post(CREATE_AGENT).contentType("text/plain").accept("application/json")
                .header("Authorization", "Bearer " + writer("unsupported-media-owner"))
                .header("Idempotency-Key", key).content("{\"name\":\"Agent\"}")).andReturn();

        assertResult(result, 415, "UNSUPPORTED_MEDIA_TYPE");
        assertThat(rowCount(key)).isZero();
    }

    @Test
    void malformedOrIncompleteRequestKeepsThePublicErrorContract() throws Exception {
        String access = writer("bad-input");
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
