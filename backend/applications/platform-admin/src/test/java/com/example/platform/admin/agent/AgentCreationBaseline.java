package com.example.platform.admin.agent;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** Optional local measurements against the same packaged server and isolated database as PackagedAdminIT. */
final class AgentCreationBaseline {
    private static final int CONCURRENCY = 8;

    static void measure(HttpClient client, HttpRequest post, ObjectMapper json, JdbcTemplate sql) throws Exception {
        try (var workers = Executors.newFixedThreadPool(CONCURRENCY)) {
            for (String scenario : new String[]{"warmup", "create", "same-key"}) {
                int count = scenario.equals("warmup") ? 40 : 200;
                boolean replay = scenario.equals("same-key");
                String prefix = UUID.randomUUID().toString();
                var tasks = new ArrayList<Callable<Sample>>();
                for (int i = 0; i < count; i++) {
                    var request = HttpRequest.newBuilder(post, (name, value) -> true)
                            .setHeader("Idempotency-Key", replay ? prefix : prefix + "-" + i).build();
                    tasks.add(() -> {
                        long start = System.nanoTime();
                        var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
                        return new Sample(response, System.nanoTime() - start);
                    });
                }
                long start = System.nanoTime();
                var results = workers.invokeAll(tasks);
                double seconds = (System.nanoTime() - start) / 1e9;
                var ids = new HashSet<String>();
                var times = new ArrayList<Long>();
                for (var result : results) {
                    Sample sample = result.get();
                    assertThat(sample.response.statusCode()).isEqualTo(201);
                    String id = json.readTree(sample.response.body()).at("/data/id").asString("");
                    assertThat(id).isNotBlank();
                    ids.add(id);
                    times.add(sample.nanos);
                }
                assertThat(ids).hasSize(replay ? 1 : count);
                assertThat(sql.queryForObject("SELECT COUNT(*) FROM agent WHERE creation_key LIKE ?",
                        Integer.class, prefix + "%")).isEqualTo(ids.size());
                times.sort(Long::compareTo);
                System.out.printf(Locale.ROOT,
                        "Agent %s: concurrency=%d n=%d rows=%d req/s=%.1f P95=%.2fms P99=%.2fms%n",
                        scenario, CONCURRENCY, count, ids.size(), count / seconds,
                        times.get((int) Math.ceil(count * 0.95) - 1) / 1e6,
                        times.get((int) Math.ceil(count * 0.99) - 1) / 1e6);
            }
        }
    }

    private record Sample(HttpResponse<byte[]> response, long nanos) {}
}
