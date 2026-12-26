package com.example.platform.support;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.example.platform.IsolatedTestContextLoader;
import com.example.platform.PlatformApplication;
import jakarta.servlet.Filter;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ExampleCompositionTest {
    static Stream<List<String>> installedProfiles() {
        var profiles = new ArrayList<>(List.of("docs"));
        if (new ClassPathResource("examples/product.yml").exists()) {
            profiles.add("product-demo");
        }
        if (new ClassPathResource("examples/agent.yml").exists()) {
            profiles.add("agent");
        }
        if (new ClassPathResource("examples/transaction.yml").exists()) {
            profiles.add("transaction-demo");
        }

        // Also verify the Agent + product migration sequence without the transaction tables.
        return Stream.of(List.of("docs", "product-demo", "agent"), List.copyOf(profiles))
                .filter(profiles::containsAll).distinct();
    }

    @ParameterizedTest
    @MethodSource("installedProfiles")
    void installedExamplesShareAdminSettingsAndKeepDistinctBeanNamesAndRoutes(List<String> profiles) {
        new WebApplicationContextRunner().withInitializer(IsolatedTestContextLoader::loadConfig)
                .withUserConfiguration(PlatformApplication.class)
                .withBean("otherJwtDecoder", JwtDecoder.class, () -> token -> {
                    throw new AssertionError("Admin routes must only use adminJwtDecoder");
                }, bean -> bean.setPrimary(true))
                .withPropertyValues("spring.profiles.active=" + String.join(",", profiles),
                        "AGENT_DB_URL=jdbc:mysql://localhost:1/test", "DEMO_DB_URL=jdbc:mysql://localhost:1/test",
                        "spring.flyway.enabled=false", "ADMIN_JWT_ISSUER=https://issuer.example.test",
                        "ADMIN_JWT_AUDIENCE=admin", "ADMIN_JWT_JWK_SET_URI=https://issuer.example.test/keys",
                        "agent.security.audience=legacy")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    if (profiles.size() > 1) {
                        assertThat(context).hasSingleBean(SqlSessionFactory.class)
                                .hasSingleBean(MybatisPlusInterceptor.class);
                        assertThat(context.getEnvironment().getProperty("admin.security.audience")).isEqualTo("admin");
                    }
                    if (profiles.contains("product-demo") && !profiles.contains("transaction-demo")) {
                        assertThat(context.getEnvironment().getProperty("spring.flyway.locations", String[].class))
                                .containsExactly("classpath:db/examples/agent", "classpath:db/examples/product");
                    }
                    var mvc = MockMvcBuilders.webAppContextSetup(context)
                            .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
                    var response = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse();
                    var spec = context.getBean(ObjectMapper.class).readTree(response.getContentAsByteArray());
                    var paths = spec.path("paths");
                    var schemas = spec.at("/components/schemas");
                    if (profiles.contains("agent")) {
                        mvc.perform(post("/api/agent/admin/agents").header("Authorization", "Bearer invalid"))
                                .andExpect(status().isUnauthorized());
                        assertThat(context).hasBean("agentDemoController").hasBean("agentDemoCreationService")
                                .hasBean("agentDemoSecurityConfig").hasBean("agentDemoSecurity")
                                .hasBean("com.example.platform.modules.agentdemo.mapper.AgentMapper");
                        assertCreationSchemas(paths.path("/api/agent/admin/agents"), schemas,
                                "DemoCreateAgentRequest", "DemoCreatedAgent");
                    }
                    if (profiles.contains("product-demo")) {
                        assertThat(context).hasBean("productDemoController").hasBean("productDemoService")
                                .hasBean("productDemoSecurityConfig").hasBean("productDemoSecurity")
                                .hasBean("com.example.platform.modules.productdemo.mapper.ProductMapper");
                        String products = "/api/product/admin/products";
                        mvc.perform(get(products).header("Authorization", "Bearer invalid"))
                                .andExpect(status().isUnauthorized());
                        assertCreationSchemas(paths.path(products + "/{sku}"), schemas,
                                "DemoProductRequest", "DemoProductResponse");
                        assertThat(schemas.at("/DemoProductRequest/properties").propertyNames())
                                .containsExactlyInAnyOrder("name", "priceCents");
                        assertThat(schemas.at("/DemoProductResponse/properties").propertyNames())
                                .containsExactlyInAnyOrder("sku", "name", "priceCents");
                        assertResponseSchema(paths.path(products).at("/get/responses/200"), schemas, "DemoProductList");
                        assertThat(schemas.at("/DemoProductList/properties/records/items/$ref").asString())
                                .isEqualTo("#/components/schemas/DemoProductResponse");
                    }
                    if (profiles.contains("transaction-demo")) {
                        mvc.perform(post("/api/transaction/admin/orders").header("Authorization", "Bearer invalid"))
                                .andExpect(status().isUnauthorized());
                        assertThat(context).hasBean("transactionDemoController").hasBean("transactionDemoOrderService")
                                .hasBean("transactionDemoSecurityConfig").hasBean("transactionDemoSecurity")
                                .hasBean("com.example.platform.modules.transactiondemo.mapper.OrderMapper")
                                .hasBean("com.example.platform.modules.transactiondemo.mapper.InventoryMapper");
                        assertCreationSchemas(paths.path("/api/transaction/admin/orders"), schemas,
                                "DemoPlaceOrderRequest", "DemoPlacedOrder");
                    }
                });
    }

    private static void assertCreationSchemas(JsonNode path, JsonNode schemas, String input, String output) {
        assertThat(path.at("/post/requestBody/content/application~1json/schema/$ref").asString())
                .isEqualTo("#/components/schemas/" + input);
        assertThat(schemas.has(input)).isTrue();
        assertResponseSchema(path.at("/post/responses/201"), schemas, output);
    }

    private static void assertResponseSchema(JsonNode response, JsonNode schemas, String output) {
        String envelope = "ApiResponse" + output;
        assertThat(response.at("/content/application~1json/schema/$ref").asString())
                .isEqualTo("#/components/schemas/" + envelope);
        assertThat(schemas.path(envelope).at("/properties/data/$ref").asString())
                .isEqualTo("#/components/schemas/" + output);
        assertThat(schemas.has(output)).isTrue();
    }
}
