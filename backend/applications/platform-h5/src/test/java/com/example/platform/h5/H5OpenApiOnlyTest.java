package com.example.platform.h5;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "springdoc.swagger-ui.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("docs")
class H5OpenApiOnlyTest {
    @Test
    void servesTheSpecificationAndDeniesSwaggerUi(@Autowired MockMvc mvc) throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").exists());
        mvc.perform(get("/v3/api-docs.yaml"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("openapi:")));
        for (String path : List.of("/swagger-ui.html", "/swagger-ui/index.html",
                "/swagger-ui/swagger-ui-bundle.js", "/v3/api-docs/swagger-config")) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
        }
    }
}
