package com.example.platform.admin;

import java.net.http.HttpResponse;
import java.sql.Connection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.springframework.context.event.ContextClosedEvent;

import static org.assertj.core.api.Assertions.assertThat;

class OrderClusterIT {
    @Test
    void competingInstancesAndGracefulShutdown() throws Exception {
        try (var issuer = new TestJwksServer()) {
            String token = OrderNode.buyerToken(issuer);
            exerciseCluster(issuer, token);
        }
    }

    private void exerciseCluster(TestJwksServer issuer, String token) throws Exception {
        try (var first = new OrderNode(issuer, token); var second = new OrderNode(issuer, token)) {
            String lastItem = first.stock(1);
            var competing = race(first, second, lastItem, key(), key());
            assertThat(competing).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(201, 409);
            assertThat(first.available(lastItem)).isZero();
            assertThat(first.sql.queryForObject("SELECT COUNT(*) FROM demo_order WHERE sku = ?",
                    Integer.class, lastItem)).isOne();

            String shared = first.stock(2);
            String key = key();
            var duplicates = race(first, second, shared, key, key);
            assertThat(duplicates).extracting(HttpResponse::statusCode).containsOnly(201);
            assertThat(first.orderId(duplicates.getFirst())).isNotBlank().isEqualTo(second.orderId(duplicates.getLast()));
            assertThat(second.available(shared)).isOne();

            exhaustAndRecover(first, second);
            drainAndReplay(first, second);
        }
    }

    private List<HttpResponse<String>> race(OrderNode first, OrderNode second, String sku,
            String firstKey, String secondKey) throws Exception {
        // Keep the first reservation blocked until both HTTP requests own independent database connections.
        try (var workers = Executors.newVirtualThreadPerTaskExecutor(); var lock = first.pool.getConnection()) {
            holdStock(lock, sku);
            var a = workers.submit(() -> first.place(sku, firstKey));
            var b = workers.submit(() -> second.place(sku, secondKey));
            await("both transactions", () -> active(first) == 2 && active(second) == 1);
            lock.rollback();
            return List.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
        }
    }

    private void exhaustAndRecover(OrderNode first, OrderNode second) throws Exception {
        String sku = second.stock(1);
        String key = key();
        try (var one = first.pool.getConnection(); var two = first.pool.getConnection()) {
            var rejected = first.place(sku, key);
            assertThat(rejected.statusCode()).isEqualTo(503);
            assertThat(rejected.body()).contains("SERVICE_UNAVAILABLE").doesNotContain("Hikari", "SQLException");
            assertThat(second.available(sku)).isOne();
            assertThat(second.place(sku, key).statusCode()).isEqualTo(201);
        }
        assertThat(first.place(sku, key).statusCode()).isEqualTo(201);
        assertThat(first.available(sku)).isZero();
    }

    private void drainAndReplay(OrderNode first, OrderNode second) throws Exception {
        String sku = second.stock(1);
        String key = key();
        var closing = new CompletableFuture<Void>();
        first.context.addApplicationListener(event -> {
            if (event instanceof ContextClosedEvent) {
                closing.complete(null);
            }
        });
        try (var workers = Executors.newVirtualThreadPerTaskExecutor(); var lock = second.pool.getConnection()) {
            holdStock(lock, sku);
            var pending = workers.submit(() -> first.place(sku, key));
            await("in-flight reservation", () -> active(first) == 1);
            var shutdown = workers.submit(first.context::close);
            closing.get(5, TimeUnit.SECONDS);
            await("HTTP listener stopped accepting connections", first::listenerStopped);
            assertThat(shutdown.isDone()).isFalse();
            assertThat(pending.isDone()).isFalse();
            lock.rollback();

            var placed = pending.get(15, TimeUnit.SECONDS);
            assertThat(placed.statusCode()).isEqualTo(201);
            shutdown.get(25, TimeUnit.SECONDS);
            assertThat(first.pool.isClosed()).isTrue();
            var replay = second.place(sku, key);
            assertThat(replay.statusCode()).isEqualTo(201);
            assertThat(second.orderId(replay)).isEqualTo(second.orderId(placed));
            assertThat(second.available(sku)).isZero();
        }
    }

    private static void holdStock(Connection connection, String sku) throws Exception {
        connection.setAutoCommit(false);
        try (var query = connection.prepareStatement("SELECT sku FROM demo_inventory WHERE sku = ? FOR UPDATE")) {
            query.setString(1, sku);
            try (var rows = query.executeQuery()) {
                assertThat(rows.next()).isTrue();
            }
        }
    }

    private static int active(OrderNode node) {
        return node.pool.getHikariPoolMXBean().getActiveConnections();
    }

    private static void await(String operation, BooleanSupplier ready) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!ready.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(ready.getAsBoolean()).as(operation).isTrue();
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
