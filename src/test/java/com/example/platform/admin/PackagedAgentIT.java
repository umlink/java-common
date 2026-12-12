package com.example.platform.admin;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class PackagedAgentIT extends AgentIntegrationSupport {
    @Test
    void keyServiceOutageIsLoggedAsUnavailableAndCanRecover(@TempDir Path workingDirectory) throws Exception {
        // Use a fresh issuer and JVM so neither a cached key nor other tests can hide the outage.
        try (var keys = new TestIssuer();
             var server = new PackagedPlatformServer(workingDirectory, environmentFor(keys));
             var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            URI base = server.awaitAddress();
            awaitReadiness(client, base);
            String key = UUID.randomUUID().toString();
            String token = keys.writer("outage-owner");
            var request = createRequest(base, key, token);

            keys.setAvailable(false);
            var unavailable = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(unavailable.statusCode()).isEqualTo(503);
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

            keys.setAvailable(true);
            assertThat(client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(201);
            assertThat(rowCount(key)).isOne();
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
            var response = client.send(post, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(201);
            var body = json.readTree(response.body());
            assertThat(body.path("code").asString()).isEqualTo("OK");
            assertThat(body.path("traceId").asString()).isEqualTo(response.headers().firstValue("X-Trace-Id").orElseThrow());
            String replayId = assertResult(create(key, "Packaged Admin", access), 201, "OK");
            assertThat(body.path("data").path("id").asString()).isEqualTo(replayId);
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

    private static Map<String, String> environmentFor(TestIssuer keys) {
        return Map.of(
                "AGENT_DB_URL", required("AGENT_TEST_DB_URL"),
                "AGENT_DB_USERNAME", required("AGENT_TEST_DB_USERNAME"),
                "AGENT_DB_PASSWORD", required("AGENT_TEST_DB_PASSWORD"),
                "AGENT_JWT_ISSUER", TestIssuer.ISSUER,
                "AGENT_JWT_AUDIENCE", TestIssuer.AUDIENCE,
                "AGENT_JWT_JWK_SET_URI", keys.keysUrl());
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

        for (String accept : List.of("text/plain", "*/*, application/json;q=0", "application/*;q=0, */*")) {
            var incompatible = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + access).header("Content-Type", "application/json")
                    .header("Accept", accept).header("Idempotency-Key", key)
                    .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"Rejected representation\"}")).build();
            var notAcceptable = client.send(incompatible, HttpResponse.BodyHandlers.ofString());
            assertThat(notAcceptable.statusCode()).as("Accept %s", accept).isEqualTo(406);
            assertThat(notAcceptable.body()).isEmpty();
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
