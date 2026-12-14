package com.example.platform.h5;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class H5ApplicationTest {
    @Test
    void defaultApplicationIsHealthyWithoutMiddleware(@Autowired MockMvc mvc) throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void h5ClasspathExcludesAdminAndUninstalledMigrations(@Autowired ApplicationContext context) throws IOException {
        assertThat(context.getResources("classpath*:com/example/platform/admin/**/*.class")).isEmpty();
        assertThat(context.getResources("classpath*:db/migration/agent/*.sql")).isEmpty();
        assertThat(context.getResources("classpath*:db/migration/product/*.sql")).isEmpty();
    }

    @Test
    void adminCreationRouteIsAbsent(@Autowired @Qualifier("requestMappingHandlerMapping")
                                    RequestMappingHandlerMapping mappings) {
        assertThat(mappings.getHandlerMethods().keySet())
                .flatExtracting(mapping -> mapping.getPatternValues())
                .doesNotContain("/api/agent/admin/agents", "/api/product/admin/products");
    }

    @Test
    void documentationRequiresOptIn(@Autowired MockMvc mvc) throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isUnauthorized());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isUnauthorized());
    }
}
