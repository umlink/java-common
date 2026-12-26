package com.example.platform.admin.agent;

import com.example.platform.admin.PackagedAdminServer;
import com.example.platform.admin.TestJwksServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

class PackagedAdminIT extends AgentIntegrationSupport {
    @Autowired TestJwksServer jwks;

    private Map<String, String> serverEnvironment(Path workingDirectory) throws Exception {
        Path config = Files.createDirectory(workingDirectory.resolve("config"));
        Files.writeString(config.resolve("application.yml"), """
                spring:
                  profiles:
                    active: [agent]
                admin:
                  security:
                    read-timeout: 750ms
                agent:
                  security:
                    allow-http-loopback: true
                platform:
                  api:
                    prefix: /edge
                    modules:
                      agent: assistants
                """);

        return Map.of(
                "AGENT_DB_URL", required("AGENT_TEST_DB_URL"),
                "AGENT_DB_USERNAME", required("AGENT_TEST_DB_USERNAME"),
                "AGENT_DB_PASSWORD", required("AGENT_TEST_DB_PASSWORD"),
                "AGENT_JWT_ISSUER", ISSUER,
                "AGENT_JWT_AUDIENCE", AUDIENCE,
                "AGENT_JWT_JWK_SET_URI", jwks.uri());
    }

    @Test
    void unavailableDatabasePreventsStartup(@TempDir Path directory) throws Exception {
        var environment = new HashMap<>(serverEnvironment(directory));
        environment.put("AGENT_DB_URL", "jdbc:mysql://127.0.0.1:1/unavailable_test?connectTimeout=1000");
        PackagedAdminServer.assertStartupFailure(directory, environment, "CommunicationsException");
    }

    @Test
    void changedMigrationPreventsStartup(@TempDir Path directory) throws Exception {
        // Compare against the applied migration without altering the test database's schema or history.
        Path migrations = Files.createDirectory(directory.resolve("migrations"));
        Files.writeString(migrations.resolve("V1__create_agent.sql"), "SELECT 1;");
        var environment = new HashMap<>(serverEnvironment(directory));
        environment.put("SPRING_FLYWAY_LOCATIONS", "filesystem:" + migrations);
        PackagedAdminServer.assertStartupFailure(directory, environment, "Migration checksum mismatch");
    }

    @Test
    void packagedAdminUsesExternalPrefixAndTheSameDatabaseContract(@TempDir Path workingDirectory) throws Exception {
        try (var server = new PackagedAdminServer(workingDirectory, serverEnvironment(workingDirectory));
             var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            URI base = server.awaitAddress();
            var health = HttpRequest.newBuilder(base.resolve("/actuator/health/readiness"))
                    .timeout(Duration.ofSeconds(10)).GET().build();
            awaitReadiness(client, health);

            String key = UUID.randomUUID().toString();
            String access = writer("packaged-admin-owner");
            URI endpoint = base.resolve("/edge/assistants/admin/agents");
            var post = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + access)
                    .header("Content-Type", "application/json").header("Idempotency-Key", key)
                    .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"Packaged Admin\"}")).build();
            jwks.unavailable();
            try {
                assertKeyServiceUnavailable(client, post, key);
            } finally {
                jwks.publish(rsa);
            }
            jwks.pause();
            try {
                assertKeyServiceUnavailable(client, post, key);
                assertThat(jwks.waiting()).as("HTTP response must precede the delayed JWKS reply").isTrue();
            } finally {
                jwks.resume();
            }
            assertRoutingFailures(client, endpoint, access, key);
            var withFallback = HttpRequest.newBuilder(post, (name, value) -> true)
                    .header("Accept", "application/json;charset=GBK, application/json;charset=UTF-8;q=0.5").build();
            var response = client.send(withFallback, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(201);
            var body = json.readTree(response.body());
            assertThat(body.path("code").asString()).isEqualTo("OK");
            assertThat(body.path("traceId").asString()).isEqualTo(response.headers().firstValue("X-Trace-Id").orElseThrow());
            String replayId = assertResult(create(key, "Packaged Admin", access), 201, "OK");
            assertThat(body.path("data").path("id").asString()).isEqualTo(replayId);
            assertThat(rowCount(key)).isOne();
            if (Boolean.getBoolean("agent.baseline")) {
                AgentCreationBaseline.measure(client, post, json, sql);
            }
        }
    }

    private void assertKeyServiceUnavailable(HttpClient client, HttpRequest post, String key) throws Exception {
        var unavailable = client.send(post, HttpResponse.BodyHandlers.ofString());
        assertThat(unavailable.statusCode()).isEqualTo(503);
        assertThat(unavailable.headers().firstValue("WWW-Authenticate")).isEmpty();
        var body = json.readTree(unavailable.body());
        assertThat(body.path("code").asString()).isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(body.path("traceId").asString()).isEqualTo(unavailable.headers().firstValue("X-Trace-Id").orElseThrow());
        assertThat(rowCount(key)).isZero();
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

        for (String accept : List.of("text/plain", "*/*, application/json;q=0", "application/json;charset=GBK")) {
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

    private static void awaitReadiness(HttpClient client, HttpRequest request) throws Exception {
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
