package com.example.platform.admin.transactiondemo;

import com.example.platform.admin.AdminIntegrationSupport;
import com.example.platform.transactiondemo.domain.Buyer;
import com.example.platform.transactiondemo.domain.OrderIntent;
import com.example.platform.transactiondemo.mapper.InventoryMapper;
import com.example.platform.transactiondemo.service.OrderService;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ActiveProfiles({"transaction-demo", "docs"})
class OrderContractIT extends AdminIntegrationSupport {
    private static final String PATH = "/api/transaction/admin/orders";
    private final String sku = UUID.randomUUID().toString().replace("-", "");
    private final String key = UUID.randomUUID().toString();
    private String owner;

    @MockitoSpyBean SqlSessionTemplate sessions;
    @Autowired OrderService orders;

    @BeforeEach
    void prepare() throws Exception {
        owner = "Bearer " + issue("buyer", "order.write");
        sql.update("INSERT INTO demo_inventory VALUES (?, 2)", sku);
    }

    @Test
    void cancellationRestoresOnceAndReplayingCreationKeepsOriginalIdentity() throws Exception {
        String id = place();
        assertThat(available()).isZero();
        mvc.perform(request("1")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        mvc.perform(post(PATH + "/" + id + "/cancel").header("Authorization", "Bearer " + issue("other", "order.write")))
                .andExpect(status().isNotFound());
        assertThat(available()).isZero();
        for (int i = 0; i < 2; i++) {
            mvc.perform(action(id, "cancel")).andExpect(status().isOk());
        }
        mvc.perform(action(id, "complete")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STATE_CONFLICT"));
        assertThat(place()).isEqualTo(id);
        assertThat(available()).isEqualTo(2);
    }

    @Test
    void insufficientStockDoesNotClaimTheKeyAndCompletedOrdersCannotBeCancelled() throws Exception {
        mvc.perform(request("3")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STATE_CONFLICT"));
        String id = place();
        mvc.perform(action(id, "complete")).andExpect(status().isOk());
        mvc.perform(action(id, "complete")).andExpect(status().isOk());
        mvc.perform(action(id, "cancel")).andExpect(status().isConflict());
        assertThat(available()).isZero();
    }

    @Test
    void rejectsUnauthorizedOrInvalidWritesBeforeReserving() throws Exception {
        mvc.perform(post(PATH)).andExpect(status().isUnauthorized());
        mvc.perform(post(PATH).header("Authorization", "Bearer " + issue("buyer", "product.write")))
                .andExpect(status().isForbidden());
        mvc.perform(request("2").accept("text/plain")).andExpect(status().isNotAcceptable());
        for (String value : new String[]{"0", "-1", "1.2", "2147483648", "null", "\"2\""}) {
            mvc.perform(request(value)).andExpect(status().isBadRequest());
        }
        assertThat(available()).isEqualTo(2);
        assertThat(orderCount()).isZero();
    }

    @Test
    void refusedJsonCannotReserveReleaseOrComplete() throws Exception {
        String excluded = "application/json;q=0, */*";
        mvc.perform(request("2").accept(excluded)).andExpect(status().isNotAcceptable());
        assertThat(orderCount()).isZero();
        assertThat(available()).isEqualTo(2);
        String id = place();
        mvc.perform(action(id, "complete").accept(excluded)).andExpect(status().isNotAcceptable());
        mvc.perform(action(id, "cancel").accept(excluded)).andExpect(status().isNotAcceptable());
        assertThat(available()).isZero();
        mvc.perform(action(id, "cancel")).andExpect(status().isOk());
        assertThat(available()).isEqualTo(2);
    }

    @Test
    void failureAfterStockUpdateRollsBackBothWritesAndAllowsRetry() {
        var buyer = new Buyer(ISSUER, "buyer");
        var intent = new OrderIntent(key, sku, 2);
        doAnswer(call -> {
            assertThat((int) call.callRealMethod()).isOne();
            assertThat(available()).isZero();
            throw new IllegalStateException("after stock update");
        }).doCallRealMethod().when(sessions).update(eq(InventoryMapper.class.getName() + ".reserve"), any());

        assertThatThrownBy(() -> orders.place(buyer, intent)).hasMessage("after stock update");
        assertThat(available()).isEqualTo(2);
        assertThat(orderCount()).isZero();
        orders.place(buyer, intent);
        assertThat(orderCount()).isOne();
        assertThat(available()).isZero();
    }

    @Test
    void publishesCreationAndBothConflictCodes() throws Exception {
        String operation = "$.paths['" + PATH + "'].post";
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".responses['201']").exists())
                .andExpect(jsonPath(operation + ".responses['200']").doesNotHaveJsonPath())
                .andExpect(jsonPath(operation + ".responses['409'].description", containsString("STATE_CONFLICT")))
                .andExpect(jsonPath(operation + ".responses['409'].description", containsString("IDEMPOTENCY_KEY_REUSED")))
                .andExpect(jsonPath(operation + ".parameters.length()").value(1))
                .andExpect(jsonPath(operation + ".parameters[0].name").value("Idempotency-Key"));
    }

    private String place() throws Exception {
        var result = mvc.perform(request("2")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").isNotEmpty()).andReturn();
        return json.readTree(result.getResponse().getContentAsByteArray()).path("data").path("id").asString();
    }

    private MockHttpServletRequestBuilder request(String quantity) {
        return post(PATH).header("Authorization", owner).header("Idempotency-Key", key)
                .contentType("application/json").content("""
                        {"sku":"%s","quantity":%s}
                        """.formatted(sku, quantity));
    }

    private MockHttpServletRequestBuilder action(String id, String action) {
        return post(PATH + "/" + id + "/" + action).header("Authorization", owner);
    }

    private int available() {
        return sql.queryForObject("SELECT available FROM demo_inventory WHERE sku = ?", Integer.class, sku);
    }

    private int orderCount() {
        return sql.queryForObject("SELECT COUNT(*) FROM demo_order WHERE sku = ?", Integer.class, sku);
    }
}
