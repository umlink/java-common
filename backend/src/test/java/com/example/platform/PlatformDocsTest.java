package com.example.platform;

import com.example.platform.modules.catalog.web.admin.CatalogFixture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@PlatformWebTest(properties = {
        "platform.api.modules.agent=test-agent-demo",
        "platform.api.modules.product=test-product-demo",
        "platform.api.modules.transaction=test-transaction-demo"
})
@Import(CatalogFixture.class)
@ActiveProfiles("docs")
class PlatformDocsTest {
    @Test
    void docsStartWithoutDatabaseAndOnlyAllowDocumentationReads(@Autowired MockMvc mvc) throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").exists())
                .andExpect(jsonPath("$.paths['/api/test-catalog/admin/items'].get").exists())
                .andExpect(jsonPath("$.paths['/api/test-agent-demo/admin/agents']").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.paths['/api/test-product-demo/admin/products']").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.paths['/api/test-transaction-demo/admin/orders']").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.code").doesNotHaveJsonPath());
        mvc.perform(get("/v3/api-docs.yaml")).andExpect(status().isOk());
        mvc.perform(get("/v3/api-docs/swagger-config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("/v3/api-docs"));
        mvc.perform(get("/swagger-ui.html")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
        mvc.perform(get("/swagger-ui/swagger-ui-bundle.js")).andExpect(status().isOk());
        mvc.perform(post("/v3/api-docs")).andExpect(status().isUnauthorized());
        mvc.perform(get("/v3/api-docs/other")).andExpect(status().isUnauthorized());
    }
}
