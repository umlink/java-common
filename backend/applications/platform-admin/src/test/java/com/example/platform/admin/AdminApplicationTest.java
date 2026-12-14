package com.example.platform.admin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AdminApplicationTest {

    @Autowired
    private MockMvc mockMvc;

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"})
    void exposesApplicationHealth(String path) throws Exception {
        mockMvc.perform(get(path))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Trace-Id", matchesPattern("[a-f0-9]{32}")))
                .andExpect(jsonPath("$.code").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void optionalControllersAreNotRegisteredByDefault(@Autowired @Qualifier("requestMappingHandlerMapping")
                                             RequestMappingHandlerMapping mappings) {
        assertThat(mappings.getHandlerMethods().values())
                .extracting(handler -> handler.getBeanType().getPackageName())
                .noneMatch(pkg -> pkg.startsWith("com.example.platform.admin.agent.")
                        || pkg.startsWith("com.example.platform.admin.productdemo.")
                        || pkg.startsWith("com.example.platform.admin.transactiondemo."));
    }

    @Test
    void publicTraceHeadersCannotChooseTheLocalTraceOrBypassSecurity() throws Exception {
        String externalTrace = "11111111111111111111111111111111";
        var result = mockMvc.perform(post("/api/test-unmapped/private")
                        .header("traceparent", "00-" + externalTrace + "-2222222222222222-01"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", org.hamcrest.Matchers.startsWith("Bearer")))
                .andExpect(jsonPath("$.success").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andReturn();
        String traceId = result.getResponse().getHeader("X-Trace-Id");
        assertThat(traceId).matches("[a-f0-9]{32}").isNotEqualTo(externalTrace);
        jsonPath("$.traceId").value(traceId).match(result);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v3/api-docs", "/v3/api-docs.yaml", "/v3/api-docs/swagger-config",
            "/swagger-ui.html", "/swagger-ui/index.html"})
    void documentationRequiresOptIn(String path) throws Exception {
        mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
    }
}
