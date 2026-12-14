package com.example.platform.modules.transactiondemo;

import com.example.platform.support.TestIssuer;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Opt in with -Dit.test=OrderLoadBaseline. Never sends traffic outside the local test application. */
class OrderLoadBaseline {
    private static final int REQUESTS = 120;
    private static final int REPLAY_INTERVAL = 5;

    @Test
    void rampAndRecover() throws Exception {
        try (var issuer = new TestIssuer(); var node = new OrderNode(issuer)) {
            String warmup = node.stock(20);
            for (int i = 0; i < 20; i++) {
                assertThat(node.place(warmup, UUID.randomUUID().toString()).statusCode()).isEqualTo(201);
            }

            int failures = 0;
            for (int concurrency : new int[]{1, 4, 12, 1}) {
                failures += measure(node, concurrency);
            }
            assertThat(failures).as("unresolved errors across all phases").isZero();
        }
    }

    private int measure(OrderNode node, int concurrency) throws Exception {
        String sku = node.stock(REQUESTS);
        String replay = UUID.randomUUID().toString();
        var original = node.place(sku, replay);
        assertThat(original.statusCode()).isEqualTo(201);
        String id = node.orderId(original);
        var metrics = node.context.getBean(MeterRegistry.class);
        var acquire = metrics.get("hikaricp.connections.acquire").timer();
        long count = acquire.count();
        double wait = acquire.totalTime(TimeUnit.MILLISECONDS);
        var start = new CountDownLatch(1);
        long[] times = new long[REQUESTS];
        var pool = node.pool.getHikariPoolMXBean();
        int peakActive = 0;
        int peakWaiting = 0;
        int errors = 0;
        try (var workers = Executors.newFixedThreadPool(concurrency)) {
            var tasks = IntStream.range(0, REQUESTS).mapToObj(i -> workers.submit(() -> {
                String key = i % REPLAY_INTERVAL == 0 ? replay : UUID.randomUUID().toString();
                start.await();
                long before = System.nanoTime();
                try {
                    var response = node.place(sku, key);
                    return response.statusCode() == 201 && (!key.equals(replay) || id.equals(node.orderId(response)));
                } catch (IOException unavailable) {
                    return false;
                } finally {
                    times[i] = System.nanoTime() - before;
                }
            })).toList();
            long begin = System.nanoTime();
            start.countDown();
            while (!tasks.stream().allMatch(Future::isDone)) {
                peakActive = Math.max(peakActive, pool.getActiveConnections());
                peakWaiting = Math.max(peakWaiting, pool.getThreadsAwaitingConnection());
                Thread.sleep(2);
            }
            double seconds = (System.nanoTime() - begin) / 1e9;
            for (var task : tasks) {
                if (!task.get()) {
                    errors++;
                }
            }
            Arrays.sort(times);
            double waitMs = (acquire.totalTime(TimeUnit.MILLISECONDS) - wait) / Math.max(1, acquire.count() - count);
            System.out.printf(Locale.ROOT,
                    "OrderLoad clients=%d requests=%d rps=%.1f p95=%.1fms p99=%.1fms errors=%.2f%% "
                            + "activePeak=%d waitingPeak=%d meanAcquire=%.2fms%n",
                    concurrency, REQUESTS, REQUESTS / seconds, percentile(times, 95), percentile(times, 99),
                    100.0 * errors / REQUESTS, peakActive, peakWaiting, waitMs);
        }
        int orders = node.sql.queryForObject("SELECT COUNT(*) FROM demo_order WHERE sku = ?", Integer.class, sku);
        assertThat(node.available(sku) + orders).as("stock conservation").isEqualTo(REQUESTS);
        if (errors == 0) {
            assertThat(orders).isEqualTo(1 + REQUESTS - REQUESTS / REPLAY_INTERVAL);
        }
        return errors;
    }

    private static double percentile(long[] sorted, int percent) {
        int rank = (int) Math.ceil(sorted.length * percent / 100.0);
        return sorted[rank - 1] / 1e6;
    }
}
