package com.example.platform.admin.productdemo.controller;

import com.example.platform.admin.AdminIntegrationSupport;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ActiveProfiles({"product-demo", "docs"})
class ProductCrudIT extends AdminIntegrationSupport {
    private static final String PRODUCTS = "/api/product/admin/products";
    private static final String ITEM = PRODUCTS + "/BOOK-1";
    private static final String BODY = """
            {"name":"  笔记本  ","priceCents":1299}
            """;
    private final String subject = UUID.randomUUID().toString();
    private String owner;

    @BeforeEach
    void signIn() throws Exception {
        owner = issue(subject, "product.read product.write");
    }

    @Test
    @Transactional
    void createPageReadUpdateAndDelete() throws Exception {
        request(post(ITEM).content(BODY), owner).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.name").value("笔记本"))
                .andExpect(jsonPath("$.data.sku").value("BOOK-1"))
                .andExpect(jsonPath("$.data.owner").doesNotExist());
        request(post(ITEM).content(BODY), owner).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_EXISTS"));
        request(post(PRODUCTS + "/BOOK-2").content(BODY), owner).andExpect(status().isCreated());
        request(get(PRODUCTS).param("size", "1").param("page", "2"), owner)
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[0].sku").value("BOOK-2"));
        String update = """
                {"name":"记事本","priceCents":0}
                """;
        request(post(ITEM + "/update").content(update), owner).andExpect(status().isOk());
        request(post(ITEM + "/update").content(update), owner).andExpect(status().isOk());
        request(get(ITEM), owner).andExpect(status().isOk()).andExpect(jsonPath("$.data.name").value("记事本"))
                .andExpect(jsonPath("$.data.priceCents").value(0));
        request(post(ITEM + "/delete"), owner).andExpect(status().isOk()).andExpect(jsonPath("$.code").value("OK"));
        request(get(ITEM), owner).andExpect(status().isNotFound());
        request(post(ITEM + "/delete"), owner).andExpect(status().isNotFound());
    }

    @Test
    @Transactional
    void checksScopesAndOwnerOnEveryOperation() throws Exception {
        mvc.perform(get(PRODUCTS)).andExpect(status().isUnauthorized());
        request(post(ITEM).content(BODY), issue(subject, "product.read")).andExpect(status().isForbidden());
        request(get(ITEM), issue(subject, "product.write")).andExpect(status().isForbidden());
        request(post(ITEM).content(BODY), issue(subject, "agent.write")).andExpect(status().isForbidden());
        request(post(ITEM).content(BODY), owner).andExpect(status().isCreated());

        String other = issue(UUID.randomUUID().toString(), "product.read product.write");
        request(get(PRODUCTS), other).andExpect(jsonPath("$.data.total").value(0));
        request(get(ITEM), other).andExpect(status().isNotFound());
        request(post(ITEM + "/update").content(BODY), other).andExpect(status().isNotFound());
        request(post(ITEM + "/delete"), other).andExpect(status().isNotFound());
        request(post(ITEM).content(BODY), other).andExpect(status().isCreated());
        request(get(ITEM), owner).andExpect(status().isOk());
    }

    @Test
    void allProductWritesHaveAnExplicitPermissionDecision(
            @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings) {
        var writes = mappings.getHandlerMethods().keySet().stream()
                .filter(mapping -> mapping.getMethodsCondition().getMethods().contains(RequestMethod.POST))
                .flatMap(mapping -> mapping.getPatternValues().stream())
                .filter(path -> path.startsWith(PRODUCTS + "/"));
        assertThat(writes).containsExactlyInAnyOrder(PRODUCTS + "/{sku}", PRODUCTS + "/{sku}/update",
                PRODUCTS + "/{sku}/delete");
    }

    @Test
    void newOperationsDoNotInheritWritePermission() throws Exception {
        request(post(ITEM + "/approve"), owner).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        request(post(PRODUCTS), owner).andExpect(status().isForbidden());
    }

    @Test
    @Transactional
    void rejectsMalformedNamesAndInvalidJsonFieldsWithoutWriting() throws Exception {
        for (String body : List.of("{\"name\":123,\"priceCents\":12}",
                "{\"name\":\"\\ud800\",\"priceCents\":12}",
                "{\"name\":\"\\udc00\",\"priceCents\":12}",
                "{\"name\":\"Book\",\"priceCents\":-1}",
                "{\"name\":\"Book\",\"priceCents\":2147483648}",
                "{\"name\":\"Book\",\"priceCents\":\"12\"}",
                "{\"name\":\"Book\",\"priceCents\":10,\"priceCents\":20}")) {
            request(post(ITEM).content(body), owner).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        request(get(ITEM), owner).andExpect(status().isNotFound());
    }

    @Test
    @Transactional
    void preservesSupplementaryCharactersAndExactIntegerPrices() throws Exception {
        String body = "{\"name\":\"\\ud83d\\udcd5\",\"priceCents\":2147483647.0}";
        request(post(ITEM).content(body), owner).andExpect(status().isCreated());
        request(get(ITEM), owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("📕"))
                .andExpect(jsonPath("$.data.priceCents").value(2147483647));
    }

    @Test
    @Transactional
    void rejectsInvalidInputAndUnacceptableResponsesBeforeWriting() throws Exception {
        request(get(PRODUCTS).param("size", "101"), owner).andExpect(status().isBadRequest());
        request(get(PRODUCTS).param("page", "0"), owner).andExpect(status().isBadRequest());
        request(post(ITEM).content("{\"name\":\"X\",\"priceCents\":1.5}"), owner)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        request(post(ITEM).content(BODY).accept("application/json;q=0, */*"), owner)
                .andExpect(status().isNotAcceptable());
        request(get(ITEM), owner).andExpect(status().isNotFound());
        request(post(ITEM).content(BODY), owner).andExpect(status().isCreated());
        request(get(ITEM).accept("application/json;q=0, */*"), owner).andExpect(status().isNotAcceptable());
        request(post(ITEM + "/update").content("{\"name\":\"changed\",\"priceCents\":0}")
                .accept("application/json;q=0, */*"), owner).andExpect(status().isNotAcceptable());
        request(post(ITEM + "/delete").accept("text/plain"), owner).andExpect(status().isNotAcceptable());
        request(get(ITEM), owner).andExpect(status().isOk()).andExpect(jsonPath("$.data.priceCents").value(1299));
    }

    @Test
    void openApiIncludesOnlyPublicInputs() throws Exception {
        var response = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse();
        var spec = json.readTree(response.getContentAsByteArray());
        var paths = spec.path("paths");
        assertThat(paths.has("/api/agent/admin/agents")).isFalse();
        var create = paths.path(PRODUCTS + "/{sku}").path("post");
        assertThat(create.path("parameters").size()).isOne();
        assertThat(create.at("/parameters/0/name").asString()).isEqualTo("sku");
        for (String path : List.of(PRODUCTS + "/{sku}", PRODUCTS + "/{sku}/update")) {
            var schema = paths.path(path).at("/post/requestBody/content/application~1json/schema");
            assertThat(schema.path("$ref").asString()).isEqualTo("#/components/schemas/ProductRequest");
        }
        var price = spec.at("/components/schemas/ProductRequest/properties/priceCents");
        assertThat(price.path("type").asString()).isEqualTo("integer");
        assertThat(price.path("minimum").intValue()).isZero();
        assertThat(price.path("maximum").intValue()).isEqualTo(2147483647);
        assertThat(create.at("/responses/409/description").asString()).contains("ALREADY_EXISTS");
        assertThat(create.path("responses").has("201")).isTrue();
        assertThat(create.path("responses").has("200")).isFalse();
        assertThat(paths.path(PRODUCTS).at("/get/responses").propertyNames())
                .contains("200", "400", "401", "403").doesNotContain("409", "415");
        assertThat(paths.path(PRODUCTS + "/{sku}/delete").at("/post/responses").has("404")).isTrue();
        assertThat(paths.path(PRODUCTS + "/{sku}/update").has("post")).isTrue();
    }

    private ResultActions request(MockHttpServletRequestBuilder request, String token) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + token).contentType("application/json"));
    }
}
