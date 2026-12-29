package com.example.platform.modules.procurement;

import com.example.platform.PlatformWebTest;
import com.example.platform.support.TestIssuer;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@PlatformWebTest
@ActiveProfiles({"procurement", "docs"})
@Import(TestIssuer.class)
@EnabledIfEnvironmentVariable(named = "PROCUREMENT_TEST_DB_URL", matches = ".+")
class ProcurementIT {
    private static final String INVENTORY = "/api/inventory/web";
    private static final String ORDERS = "/api/purchase/web/orders";
    private static final String CHAT = "/api/assistant/web/chat";
    private final String category = UUID.randomUUID().toString().substring(0, 12);
    private final String sku = category + "A";
    private final String key = UUID.randomUUID().toString();

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate sql;
    @Autowired ObjectMapper json;
    @Autowired TestIssuer issuer;
    private String auth;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url = System.getenv("PROCUREMENT_TEST_DB_URL");
        if (!url.matches("jdbc:mysql://[^/?]+/[A-Za-z0-9_]+_test(\\?.*)?")) {
            throw new IllegalArgumentException("Use a dedicated procurement database ending in _test");
        }
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> System.getenv("PROCUREMENT_TEST_DB_USERNAME"));
        registry.add("spring.datasource.password", () -> System.getenv("PROCUREMENT_TEST_DB_PASSWORD"));
    }

    @BeforeEach
    void setup() throws Exception {
        auth = token(category, "procurement.demo");
        stock("A", 6);
    }

    @AfterEach
    void removeFixture() {
        sql.update("DELETE FROM inventory_record WHERE sku IN (SELECT sku FROM inventory_item WHERE category=?)", category);
        sql.update("DELETE FROM purchase_order_item WHERE order_no IN (SELECT order_no FROM purchase_order WHERE owner_subject=?)", category);
        sql.update("DELETE FROM purchase_order WHERE owner_subject=?", category);
        sql.update("DELETE FROM inventory_item WHERE category=?", category);
    }

    private String token(String subject, String scope) throws Exception {
        return "Bearer " + issuer.token(subject, scope, TestIssuer.ISSUER, TestIssuer.AUDIENCE,
                Instant.now().plusSeconds(300));
    }

    private void stock(String suffix, int onHand) {
        sql.update("""
                INSERT INTO inventory_item (sku, name, category, supplier, unit_price_cents, on_hand, safety_qty, target_qty)
                VALUES (?, 'Keyboard', ?, 'Test', 13000, ?, 10, 20)
                """, category + suffix, category, onHand);
    }

    private MockHttpServletRequestBuilder create(String intent, String lines) {
        return post(ORDERS).header("Authorization", auth).header("Idempotency-Key", intent)
                .contentType("application/json").content("""
                        {"supplier":"Test","items":[%s]}
                        """.formatted(lines));
    }

    private String line(String suffix, String amount, int version) {
        return """
                {"sku":"%s","quantity":%s,"version":%d}
                """.formatted(category + suffix, amount, version);
    }

    private String place(String intent, String lines) throws Exception {
        var response = mvc.perform(create(intent, lines)).andExpect(status().isCreated()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).at("/data/orderNo").asString();
    }

    private int finish(String order, String action) throws Exception {
        return mvc.perform(post(ORDERS + "/" + order + "/" + action).header("Authorization", auth))
                .andReturn().getResponse().getStatus();
    }

    private JsonNode read(String path) throws Exception {
        var response = mvc.perform(get(path).header("Authorization", auth))
                .andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).get("data");
    }

    private void balances(int onHand, int transit, int movements) {
        var balance = sql.queryForMap("SELECT on_hand, in_transit, version FROM inventory_item WHERE sku=?", sku);
        assertThat(balance).containsEntry("on_hand", onHand).containsEntry("in_transit", transit)
                .containsEntry("version", 1L + movements);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM inventory_record WHERE sku=?", Integer.class, sku))
                .isEqualTo(movements);
    }

    @Test
    void chineseNameAndCaseSensitiveSkuShareTheSameSearchBox() throws Exception {
        sql.update("UPDATE inventory_item SET name='机械键盘' WHERE sku=?", sku);
        String scope = "?category=" + category + "&keyword=";
        assertThat(read(INVENTORY + "/overview" + scope + "键盘").get("total").asInt()).isOne();
        assertThat(read(INVENTORY + "/products" + scope + "键盘").at("/records/0/sku").asString()).isEqualTo(sku);
        assertThat(read(INVENTORY + "/products" + scope + "鼠标").get("total").asInt()).isZero();
        assertThat(read(INVENTORY + "/products" + scope + sku.toLowerCase()).get("total").asInt()).isZero();
        assertThat(read(ORDERS + "?sku=键盘").get("total").asInt()).isZero();
    }

    @Test
    void countBySkuAndDeductPendingDeliveriesFromSuggestions() throws Exception {
        stock("B", 0);
        stock("C", 10);
        stock("D", 3);
        place(key, line("D", "7", 1) + "," + line("A", "2", 1));
        String scope = "?category=" + category;
        var metrics = read(INVENTORY + "/overview" + scope);
        assertThat(metrics.get("total").asInt()).isEqualTo(4);
        assertThat(metrics.get("out").asInt()).isEqualTo(1);
        assertThat(metrics.get("low").asInt()).isEqualTo(2);
        var alerts = read(INVENTORY + "/products" + scope + "&status=ALERT&size=2&page=2");
        assertThat(alerts.get("total").asInt()).isEqualTo(3);
        assertThat(alerts.at("/records/0/sku").asString()).isEqualTo(sku);
        assertThat(read(INVENTORY + "/products" + scope + "&status=ALERT&hasTransit=false").get("total").asInt())
                .isEqualTo(1);
        var plan = read(INVENTORY + "/replenishment" + scope);
        assertThat(plan.at("/groups/0/items").size()).isEqualTo(2);
        assertThat(plan.at("/groups/0/items/0/suggestedQty").asInt()).isEqualTo(12);
        assertThat(plan.get("totalCents").asString()).isEqualTo("416000");
        var list = read(ORDERS + "?sku=" + sku);
        assertThat(list.get("total").asInt()).isOne();
        assertThat(list.at("/records/0/totalCents").asString()).isEqualTo("117000");
        assertThat(read(ORDERS + "?status=PENDING&supplier=Test").get("total").asInt()).isOne();
        assertThat(read(ORDERS + "?status=CANCELLED").get("total").asInt()).isZero();
        assertThat(read(INVENTORY + "/products" + scope + "&needsReplenishment=true").get("total").asInt())
                .isEqualTo(2);
        var emptyPage = read(INVENTORY + "/products" + scope + "&page=3&size=2");
        assertThat(emptyPage.get("total").asInt()).isEqualTo(4);
        assertThat(emptyPage.get("records").size()).isZero();
        var selection = read(INVENTORY + "/products?skus=" + sku + "," + category + "D&size=100");
        assertThat(selection.get("total").asInt()).isEqualTo(2);
        assertThat(selection.at("/records/0/inTransit").asInt()).isEqualTo(7);
        mvc.perform(get(INVENTORY + "/products").header("Authorization", auth)
                .param("skus", "K87,".repeat(100) + "M20"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void stableIdentityAndPriceAfterReceiptOrReplay() throws Exception {
        String item = line("A", "10", 1);
        String id = place(key, item);
        balances(6, 10, 1);
        assertThat(read(INVENTORY + "/products/" + sku).get("suggestedQty").asInt()).isZero();
        mvc.perform(create(key, line("A", "11", 1))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        sql.update("UPDATE inventory_item SET name='Changed',unit_price_cents=1,active=false,version=version+1 WHERE sku=?", sku);
        assertThat(read(ORDERS + "/" + id).at("/items/0/name").asString()).isEqualTo("Keyboard");
        assertThat(read(ORDERS + "/" + id).get("totalCents").asString()).isEqualTo("130000");
        assertThat(finish(id, "receive")).isEqualTo(200);
        assertThat(finish(id, "receive")).isEqualTo(200);
        assertThat(finish(id, "cancel")).isEqualTo(409);
        assertThat(place(key, item)).isEqualTo(id);
        assertThat(sql.queryForObject("SELECT on_hand FROM inventory_item WHERE sku=?", Integer.class, sku)).isEqualTo(16);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM inventory_record WHERE order_no=?", Integer.class, id)).isEqualTo(2);
    }

    @Test
    void noPartialReservationOrOrderWhenSecondLineChanged() throws Exception {
        stock("B", 2);
        mvc.perform(create(key, line("A", "10", 1) + "," + line("B", "5", 2))).andExpect(status().isConflict());
        balances(6, 0, 0);
        assertThat(read(ORDERS).get("total").asInt()).isZero();
        String id = place(key, line("A", "10", 1));
        place(UUID.randomUUID().toString(), line("A", "3", 2));
        assertThat(finish(id, "cancel")).isEqualTo(200);
        assertThat(finish(id, "cancel")).isEqualTo(200);
        assertThat(place(key, line("A", "10", 1))).isEqualTo(id);
        balances(6, 3, 3);
    }

    @Test
    void brokenSecondBalanceRollsBackReceiptOfTheFirstLine() throws Exception {
        stock("B", 2);
        String id = place(key, line("B", "5", 1) + "," + line("A", "10", 1));
        sql.update("UPDATE inventory_item SET in_transit=4 WHERE sku=?", category + "B");
        assertThat(finish(id, "receive")).isEqualTo(500);
        assertThat(read(ORDERS + "/" + id).get("status").asString()).isEqualTo("PENDING");
        balances(6, 10, 1);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM inventory_record WHERE order_no=?", Integer.class, id))
                .isEqualTo(2);
    }

    @Test
    void identityScopeAndInputRejectionsHaveNoSideEffects() throws Exception {
        mvc.perform(get(INVENTORY + "/overview")).andExpect(status().isUnauthorized());
        mvc.perform(post(ORDERS).header("Authorization", token(category, "other"))).andExpect(status().isForbidden());
        mvc.perform(create(key, line("A", "1", 1)).accept("application/json;q=0,*/*"))
                .andExpect(status().isNotAcceptable());
        for (String value : List.of("1.1", "-1", "0", "2147483648", "\"2\"", "null")) {
            mvc.perform(create(key, line("A", value, 1))).andExpect(status().isBadRequest());
        }
        mvc.perform(create(key, line("A", "1", 1) + "," + line("A", "2", 1))).andExpect(status().isBadRequest());
        balances(6, 0, 0);
        String id = place(key, line("A", "2", 1));
        auth = token("other", "procurement.demo");
        mvc.perform(get(ORDERS + "/" + id).header("Authorization", auth)).andExpect(status().isNotFound());
        assertThat(finish(id, "receive")).isEqualTo(404);
        balances(6, 2, 1);
    }

    @Test
    void duplicateCreationAndOppositeTerminalActionsAreSerialized() throws Exception {
        Callable<String> submit = () -> place(key, line("A", "10", 1));
        var ids = race(submit, submit);
        assertThat(ids.getFirst()).isEqualTo(ids.getLast());
        balances(6, 10, 1);
        String id = ids.getFirst();
        var statuses = race(() -> finish(id, "receive"), () -> finish(id, "cancel"));
        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        balances(statuses.getFirst() == 200 ? 16 : 6, 0, 2);
    }

    @Test
    void distinctIntentsCannotUseSameSnapshotTwice() throws Exception {
        Callable<Integer> submit = () -> mvc.perform(create(UUID.randomUUID().toString(), line("A","1",1)))
                .andReturn().getResponse().getStatus();
        assertThat(race(submit, submit)).containsExactlyInAnyOrder(201, 409);
        balances(6, 1, 1);
    }

    private static <T> List<T> race(Callable<T> left, Callable<T> right) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = executor.submit(() -> { barrier.await(10, TimeUnit.SECONDS); return left.call(); });
            var b = executor.submit(() -> { barrier.await(10, TimeUnit.SECONDS); return right.call(); });
            return List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
        }
    }

    @Test
    void assistantOffLeavesInventoryAvailableAndContractsVisible() throws Exception {
        mvc.perform(post(CHAT).contentType("application/json").header("Authorization", auth)
                .content("{\"conversationId\":\"" + key + "\",\"message\":\"hello\"}"))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(post(CHAT + "/clear").header("Authorization", auth).contentType("application/json")
                .content("{\"conversationId\":\"" + key + "\"}")).andExpect(status().isOk());
        mvc.perform(post(CHAT + "/stop").header("Authorization", auth).contentType("application/json")
                .content("{\"conversationId\":\"" + key + "\"}")).andExpect(status().isOk());
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['" + CHAT + "'].post.responses['200'].content['text/event-stream']").exists())
                .andExpect(jsonPath("$.paths['" + ORDERS + "'].post.responses['201']").exists())
                .andExpect(jsonPath("$.components.schemas.Draft.properties.items.items['$ref']").value("#/components/schemas/DraftLine"))
                .andExpect(jsonPath("$.components.schemas.Detail.properties.items.items['$ref']").value("#/components/schemas/OrderLine"))
                .andExpect(jsonPath("$.components.schemas.OrderLine.properties.subtotalCents.type").value("string"))
                .andExpect(jsonPath("$.components.schemas.DraftLine.properties.version").exists())
                .andExpect(jsonPath("$.paths['" + INVENTORY + "/overview'].get.security").exists());
    }
}
