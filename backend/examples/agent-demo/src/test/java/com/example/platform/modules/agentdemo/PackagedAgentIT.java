package com.example.platform.modules.agentdemo;

import com.example.platform.support.TestIssuer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

class PackagedAgentIT extends AgentIntegrationSupport {
    @ParameterizedTest
    @EnumSource(TestIssuer.Outage.class)
    void keyServiceOutageIsLoggedAsUnavailableAndCanRecover(TestIssuer.Outage outage,
                                                           @TempDir Path workingDirectory) throws Exception {
        // Use a fresh issuer and JVM so neither a cached key nor other tests can hide the outage.
        try (var keys = new TestIssuer();
             var server = new PackagedPlatformServer(workingDirectory, outageEnvironment(keys, outage));
             var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            URI base = server.awaitAddress();
            awaitReadiness(client, base);
            String key = UUID.randomUUID().toString();
            String token = keys.writer("outage-owner");
            var request = createRequest(base, key, token);

            keys.fail(outage);
            var unavailable = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(unavailable.statusCode()).isEqualTo(503);
            if (outage == TestIssuer.Outage.SLOW_RESPONSE) {
                assertThat(keys.responsePending()).as("JWKS request still awaiting a response").isTrue();
            }
            assertThat(unavailable.headers().firstValue("WWW-Authenticate")).isEmpty();
            String trace = unavailable.headers().firstValue("X-Trace-Id").orElseThrow();
            assertThat(trace).matches("[0-9a-f]{32}");
            var body = json.readTree(unavailable.body());
            assertThat(body.path("traceId").asString()).isEqualTo(trace);
            assertThat(body.path("code").asString()).isEqualTo("SERVICE_UNAVAILABLE");
            assertThat(body.path("message").asString()).isEqualTo("服务暂时不可用");
            assertThat(body.path("data").isNull()).isTrue();
            String line = server.awaitFirstPostLog();
            assertThat(line).doesNotContain(token, keys.keysUrl());
            var log = json.readTree(line);
            assertThat(log.path("traceId").asString()).isEqualTo(trace);
            assertThat(log.path("status").asInt()).isEqualTo(503);
            assertThat(log.path("code").asString()).isEqualTo("SERVICE_UNAVAILABLE");
            assertThat(rowCount(key)).isZero();

            keys.recover();
            assertThat(client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(201);
            assertThat(rowCount(key)).isOne();
        }
    }

    @Test
    void newKeyIdRefreshesCachedKeysAndRetiresTheOldKey(@TempDir Path workingDirectory) throws Exception {
        try (var keys = new TestIssuer();
             var server = new PackagedPlatformServer(workingDirectory, environmentFor(keys));
             var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            URI base = server.awaitAddress();
            awaitReadiness(client, base);
            String key = UUID.randomUUID().toString();
            String oldToken = keys.writer("rotation-owner");
            var original = createRequest(base, key, oldToken);
            assertThat(client.send(original, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(201);

            keys.rotateKey();
            // Only the cached key can still validate this token. The new kid must force a refresh.
            assertThat(client.send(original, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(201);
            var rotated = createRequest(base, key, keys.writer("rotation-owner"));
            assertThat(client.send(rotated, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(201);
            assertThat(rowCount(key)).isOne();

            String rejectedKey = UUID.randomUUID().toString();
            var retired = client.send(createRequest(base, rejectedKey, oldToken), HttpResponse.BodyHandlers.ofString());
            assertThat(retired.statusCode()).isEqualTo(401);
            assertThat(retired.headers().firstValue("WWW-Authenticate").orElseThrow()).contains("error=\"invalid_token\"");
            var error = json.readTree(retired.body());
            assertThat(error.path("code").asString()).isEqualTo("UNAUTHENTICATED");
            assertThat(error.path("traceId").asString()).isEqualTo(retired.headers().firstValue("X-Trace-Id").orElseThrow());
            assertThat(rowCount(rejectedKey)).isZero();
        }
    }

    @Test
    void packagedApplicationUsesExternalPrefixAndTheSameDatabaseContract(@TempDir Path workingDirectory) throws Exception {
        var environment = environmentFor(issuer);
        try (var server = new PackagedPlatformServer(workingDirectory, environment);
             var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            URI base = server.awaitAddress();
            awaitReadiness(client, base);

            String key = UUID.randomUUID().toString();
            String access = issuer.writer("packaged-admin-owner");
            var post = createRequest(base, key, access);
            assertRoutingFailures(client, post.uri(), access, key);
            var withFallback = HttpRequest.newBuilder(post, (name, value) -> true)
                    .setHeader("Accept", "application/json;charset=GBK, application/json;charset=UTF-8;q=0.5").build();
            var response = client.send(withFallback, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(201);
            var body = json.readTree(response.body());
            assertThat(body.path("code").asString()).isEqualTo("OK");
            assertThat(body.path("message").asString()).isEqualTo("成功");
            assertThat(body.path("traceId").asString()).isEqualTo(response.headers().firstValue("X-Trace-Id").orElseThrow());
            String replayId = assertResult(create(key, "Packaged Admin", access), 201, "OK");
            assertThat(body.path("data").path("id").asString()).isEqualTo(replayId);
            var conflict = HttpRequest.newBuilder(withFallback, (name, value) -> true)
                    .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"Different\"}")).build();
            var rejected = client.send(conflict, HttpResponse.BodyHandlers.ofString());
            assertThat(rejected.statusCode()).isEqualTo(409);
            assertThat(json.readTree(rejected.body()).path("code").asString()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
            assertThat(rowCount(key)).isOne();
        }
    }

    private static HttpRequest createRequest(URI base, String key, String access) {
        return HttpRequest.newBuilder(base.resolve("/edge/assistants/admin/agents"))
                .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + access)
                .header("Accept", "application/*;q=0, application/json;q=0.5")
                .header("Content-Type", "application/json").header("Idempotency-Key", key)
                .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"Packaged Admin\"}")).build();
    }

    private static Map<String, String> environmentFor(TestIssuer keys) throws Exception {
        return Map.of(
                "AGENT_DB_URL", databaseUrl(),
                "AGENT_DB_USERNAME", required("AGENT_TEST_DB_USERNAME"),
                "AGENT_DB_PASSWORD", required("AGENT_TEST_DB_PASSWORD"),
                "AGENT_JWT_ISSUER", TestIssuer.ISSUER,
                "AGENT_JWT_AUDIENCE", TestIssuer.AUDIENCE,
                "AGENT_JWT_JWK_SET_URI", keys.keysUrl());
    }

    private static Map<String, String> outageEnvironment(TestIssuer keys, TestIssuer.Outage outage) throws Exception {
        var environment = new HashMap<>(environmentFor(keys));
        if (outage == TestIssuer.Outage.SLOW_RESPONSE) {
            environment.put("ADMIN_SECURITY_READ_TIMEOUT", "500ms");
        }
        return environment;
    }

    private void assertRoutingFailures(HttpClient client, URI endpoint, String access, String key) throws Exception {
        var anonymousGet = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(10)).GET().build();
        assertThat(client.send(anonymousGet, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(401);

        var get = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + access).header("Accept", "application/json").GET().build();
        var wrongMethod = client.send(get, HttpResponse.BodyHandlers.ofString());
        assertThat(wrongMethod.statusCode()).isEqualTo(405);
        assertThat(wrongMethod.headers().firstValue("Allow")).contains("POST");
        var error = json.readTree(wrongMethod.body());
        assertThat(error.propertyNames()).containsExactlyInAnyOrder("code", "message", "data", "traceId");
        assertThat(error.path("code").asString()).isEqualTo("METHOD_NOT_ALLOWED");
        assertThat(error.path("data").isNull()).isTrue();
        assertThat(error.path("traceId").asString())
                .isEqualTo(wrongMethod.headers().firstValue("X-Trace-Id").orElseThrow());

        for (String accept : List.of("text/plain", "*/*, application/json;q=0", "application/*;q=0, */*",
                "application/json;Q=0, */*", "application/json;Q=2", "application/json;Q=invalid",
                "application/json;charset=GBK",
                "application/json;profile=alpha, application/json;q=0")) {
            var incompatible = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + access).header("Content-Type", "application/json")
                    .header("Accept", accept).header("Idempotency-Key", key)
                    .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"Rejected representation\"}")).build();
            var notAcceptable = client.send(incompatible, HttpResponse.BodyHandlers.ofString());
            assertThat(notAcceptable.statusCode()).as("Accept %s", accept).isEqualTo(406);
            assertThat(notAcceptable.body()).isEmpty();
            assertThat(notAcceptable.headers().firstValue("Accept")).contains("application/json");
            assertThat(notAcceptable.headers().firstValue("X-Trace-Id").orElseThrow()).matches("[0-9a-f]{32}");
            assertThat(rowCount(key)).isZero();
        }
    }

    private static void awaitReadiness(HttpClient client, URI base) throws Exception {
        var request = HttpRequest.newBuilder(base.resolve("/actuator/health/readiness"))
                .timeout(Duration.ofSeconds(10)).GET().build();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        int status;
        do {
            status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status != 503) {
                break;
            }
            Thread.sleep(100);
        } while (System.nanoTime() < deadline);
        assertThat(status).as("Admin readiness").isEqualTo(200);
    }
}
