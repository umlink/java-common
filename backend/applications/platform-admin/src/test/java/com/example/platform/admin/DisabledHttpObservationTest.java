package com.example.platform.admin;

import com.example.platform.common.web.ApiResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "management.observations.enable.http.server.requests=false")
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class DisabledHttpObservationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void healthAndErrorsKeepLocalCorrelationWhenHttpObservationIsDisabled(CapturedOutput output) throws Exception {
        String before = MDC.get("traceId");
        var health = mvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk()).andReturn().getResponse();
        var denied = mvc.perform(post("/api/agent/admin/agents")
                        .header("Authorization", "Bearer rejected-token")
                        .header("Cookie", "session=rejected-cookie"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED")).andReturn().getResponse();
        String traceId = denied.getHeader(ApiResponse.TRACE_HEADER);
        assertThat(traceId).matches("[0-9a-f]{32}").isNotEqualTo(health.getHeader(ApiResponse.TRACE_HEADER));
        assertThat(json.readTree(denied.getContentAsByteArray()).path("traceId").asString()).isEqualTo(traceId);
        assertThat(MDC.get("traceId")).isEqualTo(before);
        assertThat(output.getAll()).doesNotContain("rejected-token", "rejected-cookie");
        assertThat(output.getOut().lines().filter(line -> line.contains(traceId)))
                .anySatisfy(line -> {
                    assertThat(line).contains("\"code\":\"UNAUTHENTICATED\"");
                    assertThat(line).contains("\"status\":401");
                });
    }
}
