package com.example.platform.admin;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.platform.agent.domain.AgentName;
import com.example.platform.agent.domain.CreationKey;
import com.example.platform.agent.service.management.AgentCreationService;
import com.example.platform.framework.logging.ApiResultLoggingAdvice;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.mybatis.spring.SqlSessionTemplate;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties = "spring.config.location=classpath:/")
@AutoConfigureMockMvc
@ActiveProfiles("agent")
class AgentCreationIT {
    private static final String CREATE_AGENT = "/api/agent/admin/agents";
    private static final String ISSUER = "https://issuer.example.test";
    private static final String AUDIENCE = "agent-api";
    private static RSAKey rsa;
    private static TestJwksServer jwks;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry config) throws Exception {
        String url = System.getenv("AGENT_TEST_DB_URL");
        if (url == null || !url.matches("jdbc:mysql://[^/?]+/[a-zA-Z0-9_]+_test(\\?.*)?")) {
            throw new IllegalArgumentException("AGENT_TEST_DB_URL must point to a dedicated MySQL database ending in _test");
        }
        if ("true".equalsIgnoreCase(System.getenv("CI"))) {
            try (var connection = DriverManager.getConnection(url, required("AGENT_TEST_DB_USERNAME"),
                    required("AGENT_TEST_DB_PASSWORD"))) {
                var metadata = connection.getMetaData();
                assertThat(metadata.getDatabaseProductName()).isEqualTo("MySQL");
                assertThat(metadata.getDatabaseMajorVersion()).isEqualTo(8);
                assertThat(metadata.getDatabaseMinorVersion()).as("release checks require MySQL 8.4 LTS").isEqualTo(4);
            }
        }
        config.add("spring.datasource.url", () -> url);
        config.add("spring.datasource.username", () -> required("AGENT_TEST_DB_USERNAME"));
        config.add("spring.datasource.password", () -> required("AGENT_TEST_DB_PASSWORD"));
        rsa = new RSAKeyGenerator(2048).keyID("integration").generate();
        jwks = new TestJwksServer();
        jwks.publish(rsa);
        config.add("agent.security.allow-http-loopback", () -> true);
        config.add("agent.security.issuer", () -> ISSUER);
        config.add("agent.security.audience", () -> AUDIENCE);
        config.add("agent.security.jwk-set-uri", jwks::uri);
    }

    private static String required(String variable) {
        String value = System.getenv(variable);
        if (value == null) {
            throw new IllegalArgumentException("Set " + variable + " for the dedicated integration database");
        }
        return value;
    }

    @AfterAll
    static void closeKeys() {
        if (jwks != null) {
            jwks.close();
        }
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate sql;
    @Autowired ObjectMapper json;
    @Autowired AgentCreationService service;
    @Autowired TransactionTemplate transaction;
    @Autowired SqlSessionTemplate sessions;

    private String token(String subject, String scope, String issuer, String audience, Instant expires, RSAKey signingKey)
            throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(issuer).subject(subject).audience(audience)
                .claim("scope", scope).expirationTime(Date.from(expires)).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("integration").build(), claims);
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }

    private String writer(String subject) throws Exception {
        return token(subject, "agent.write", ISSUER, AUDIENCE, Instant.now().plusSeconds(300), rsa);
    }

    private MvcResult create(String key, String name, String token) throws Exception {
        return createAt(CREATE_AGENT, key, name, token);
    }

    private MvcResult createAt(String path, String key, String name, String token) throws Exception {
        var request = post(path).contentType("application/json")
                .header("Idempotency-Key", key).content(json.writeValueAsString(Map.of("name", name)));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mvc.perform(request).andReturn();
    }

    private String assertResult(MvcResult result, int status, String code) throws Exception {
        var response = result.getResponse();
        assertThat(response.getStatus()).isEqualTo(status);
        var body = json.readTree(response.getContentAsByteArray());
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("code", "message", "data", "traceId");
        if (status >= 400) {
            assertThat(body.path("data").isNull()).isTrue();
        } else {
            assertThat(body.path("data").propertyNames()).containsExactly("id");
        }
        assertThat(body.path("code").asString()).isEqualTo(code);
        assertThat(result.getRequest().getAttribute(ApiResultLoggingAdvice.RESULT_CODE_ATTRIBUTE)).isEqualTo(code);
        String traceId = response.getHeader("X-Trace-Id");
        assertThat(traceId).matches("[0-9a-f]{32}").isNotEqualTo("0".repeat(32));
        assertThat(body.path("traceId").asString()).isEqualTo(traceId);
        return body.path("data").path("id").asString("");
    }

    @Test
    void recordsDatabaseAndJvmMetrics(@Autowired MeterRegistry metrics) {
        assertThat(sql.queryForObject("SELECT 1", Integer.class)).isOne();
        assertThat(metrics.get("hikaricp.connections.acquire").timer().count()).isPositive();
        assertThat(metrics.get("jvm.memory.used").tag("area", "heap").gauges()).isNotEmpty();
    }

    @Test
    void paginatesOnlyVisibleAgentsInStableOrder() {
        sessions.getConfiguration().addMapper(AgentPageMapper.class);
        var mapper = sessions.getMapper(AgentPageMapper.class);
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            String subject = UUID.randomUUID().toString();
            var expectedIds = new ArrayList<String>();
            for (int index = 0; index < 101; index++) {
                expectedIds.add(service.create(ISSUER, subject, new CreationKey("row-" + index), new AgentName("Visible")));
            }
            expectedIds.sort(String::compareTo);
            var sameKey = new CreationKey("row-0");
            service.create(ISSUER, subject + "-other", sameKey, new AgentName("Other subject"));
            service.create("https://other.example.test", subject, sameKey, new AgentName("Other issuer"));

            var visible = Wrappers.lambdaQuery(AgentPageRow.class)
                    .select(AgentPageRow::getId)
                    .eq(AgentPageRow::getCreatorIssuer, ISSUER)
                    .eq(AgentPageRow::getCreatorSubject, subject)
                    .orderByAsc(AgentPageRow::getId);

            var first = mapper.selectPage(new Page<>(1, 2), visible);
            assertThat(first.getTotal()).isEqualTo(101);
            assertThat(first.getRecords()).extracting(AgentPageRow::getId).containsExactlyElementsOf(expectedIds.subList(0, 2));

            var next = mapper.selectPage(new Page<>(2, 2), visible);
            assertThat(next.getTotal()).isEqualTo(101);
            assertThat(next.getRecords()).extracting(AgentPageRow::getId).containsExactlyElementsOf(expectedIds.subList(2, 4));

            var beyondLast = mapper.selectPage(new Page<>(52, 2), visible);
            assertThat(beyondLast.getCurrent()).isEqualTo(52);
            assertThat(beyondLast.getTotal()).isEqualTo(101);
            assertThat(beyondLast.getRecords()).isEmpty();

            var capped = mapper.selectPage(new Page<>(1, 101), visible);
            assertThat(capped.getSize()).isEqualTo(100);
            assertThat(capped.getRecords()).hasSize(100);
        });
    }

    interface AgentPageMapper extends BaseMapper<AgentPageRow> {}

    @TableName("agent")
    static class AgentPageRow {
        @TableId(type = IdType.INPUT)
        private String id;
        private String creatorIssuer;
        private String creatorSubject;

        public String getId() {
            return id;
        }

        public String getCreatorIssuer() {
            return creatorIssuer;
        }

        public String getCreatorSubject() {
            return creatorSubject;
        }
    }

    @Test
    void replayAfterRenameReturnsOriginalIdAndRejectsDifferentInput() throws Exception {
        String key = UUID.randomUUID().toString();
        String access = writer("owner");
        var first = create(key, " Agent One ", access);
        String id = assertResult(first, 201, "OK");
        assertThat(id).isNotBlank();
        sql.update("UPDATE agent SET display_name = ? WHERE id = ?", "Renamed", id);
        var replay = create(key, "Agent One", access);
        assertThat(assertResult(replay, 201, "OK")).isEqualTo(id);
        assertThat(replay.getResponse().getHeader("X-Trace-Id")).isNotEqualTo(first.getResponse().getHeader("X-Trace-Id"));
        assertResult(create(key, "Other", access), 409, "IDEMPOTENCY_KEY_REUSED");
        assertThat(sql.queryForObject("SELECT display_name FROM agent WHERE id = ?", String.class, id)).isEqualTo("Renamed");
        assertThat(assertResult(create(key, "Other", writer("second-owner")), 201, "OK")).isNotEqualTo(id);
    }

    @Test
    void validatesKeyAndNameBoundariesBeforeWriting() throws Exception {
        String subject = UUID.randomUUID().toString();
        String access = writer(subject);
        String key = UUID.randomUUID() + "._:-" + "k".repeat(60);
        assertThat(key).hasSize(100);
        for (String invalid : List.of(key + "x", key.substring(0, 99) + "/", key.substring(0, 99) + "中")) {
            var result = create(invalid, "Agent", access);
            assertResult(result, 400, "VALIDATION_FAILED");
            assertThat(json.readTree(result.getResponse().getContentAsByteArray()).path("message").asString())
                    .isEqualTo("Idempotency-Key 应为 1 至 100 个字母、数字、点、下划线、冒号或连字符");
        }
        assertResult(create(key, "Agent\nName", access), 400, "VALIDATION_FAILED");
        // Invalid keys may be unrepresentable in the ASCII column or truncated on insert.
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM agent WHERE creator_subject = ?", Integer.class, subject))
                .isZero();
        assertThat(assertResult(create(key, "Agent", access), 201, "OK")).isNotBlank();
        assertThat(rowCount(key)).isOne();
    }

    @Test
    void distinguishesTheSameSubjectAtDifferentIssuers() {
        var key = new CreationKey(UUID.randomUUID().toString());
        var name = new AgentName("Agent");
        String first = service.create(ISSUER, "owner", key, name);
        String second = service.create("https://other.example.test", "owner", key, name);
        assertThat(second).isNotEqualTo(first);
        assertThat(rowCount(key.value())).isEqualTo(2);
    }

    @Test
    void retiredAdminPathDoesNotCreateAnAgent() throws Exception {
        String key = UUID.randomUUID().toString();
        assertResult(createAt("/api/admin/agents", key, "Retired route", writer("owner")), 401, "UNAUTHENTICATED");
        assertThat(rowCount(key)).isZero();
    }

    @Test
    void concurrentRequestsCommitOneAgent() throws Exception {
        String key = UUID.randomUUID().toString();
        String access = writer("racing-owner");
        var results = createConcurrently(key, access, "Concurrent", "Concurrent");
        assertThat(assertResult(results.get(0), 201, "OK"))
                .isEqualTo(assertResult(results.get(1), 201, "OK"));
        assertThat(rowCount(key)).isOne();
    }

    @Test
    void concurrentRequestsWithDifferentNamesKeepOnlyTheWinner() throws Exception {
        String key = UUID.randomUUID().toString();
        String access = writer("conflicting-owner");
        List<String> names = List.of("First name", "Second name");
        var results = createConcurrently(key, access, names.get(0), names.get(1));

        assertThat(results).extracting(result -> result.getResponse().getStatus()).containsExactlyInAnyOrder(201, 409);
        int winner = results.get(0).getResponse().getStatus() == 201 ? 0 : 1;
        String id = assertResult(results.get(winner), 201, "OK");
        assertThat(id).isNotBlank();
        assertResult(results.get(1 - winner), 409, "IDEMPOTENCY_KEY_REUSED");

        assertThat(rowCount(key)).isOne();
        assertThat(sql.queryForObject("SELECT creation_name FROM agent WHERE id = ? AND creation_key = ?",
                String.class, id, key)).isEqualTo(names.get(winner));
    }

    private List<MvcResult> createConcurrently(String key, String access, String firstName, String secondName)
            throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            List<Future<MvcResult>> requests = new ArrayList<>(2);
            for (String name : List.of(firstName, secondName)) {
                requests.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new AssertionError("start barrier timed out");
                    }
                    return create(key, name, access);
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            return List.of(requests.get(0).get(15, TimeUnit.SECONDS), requests.get(1).get(15, TimeUnit.SECONDS));
        }
    }

    @Test
    void rolledBackCreationCanBeRetried() {
        var key = new CreationKey(UUID.randomUUID().toString());
        transaction.executeWithoutResult(tx -> {
            service.create(ISSUER, "retry-owner", key, new AgentName("First"));
            tx.setRollbackOnly();
        });
        assertThat(rowCount(key.value())).isZero();
        service.create(ISSUER, "retry-owner", key, new AgentName("Second"));
        assertThat(rowCount(key.value())).isOne();
    }

    @Test
    void unsupportedRequestContentTypeIsRejectedBeforeWriting() throws Exception {
        String key = UUID.randomUUID().toString();
        var result = mvc.perform(post(CREATE_AGENT).contentType("text/plain").accept("application/json")
                .header("Authorization", "Bearer " + writer("unsupported-media-owner"))
                .header("Idempotency-Key", key).content("{\"name\":\"Agent\"}")).andReturn();

        assertResult(result, 415, "UNSUPPORTED_MEDIA_TYPE");
        assertThat(rowCount(key)).isZero();
    }

    @Test
    void malformedOrIncompleteRequestKeepsThePublicErrorContract() throws Exception {
        String access = writer("bad-input");
        var malformed = mvc.perform(post(CREATE_AGENT).contentType("application/json")
                .header("Authorization", "Bearer " + access)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .content("{")).andReturn();
        assertResult(malformed, 400, "VALIDATION_FAILED");
        var missingKey = mvc.perform(post(CREATE_AGENT).contentType("application/json")
                .header("Authorization", "Bearer " + access).content("{\"name\":\"Agent\"}")).andReturn();
        assertResult(missingKey, 400, "VALIDATION_FAILED");
        assertThat(json.readTree(missingKey.getResponse().getContentAsByteArray()).path("message").asString())
                .isEqualTo("缺少请求头 Idempotency-Key");
    }

    @Test
    void securityChainRejectsInvalidIdentityAndMissingPermissionBeforeWrites() throws Exception {
        String key = UUID.randomUUID().toString();
        Instant valid = Instant.now().plusSeconds(300);
        for (String invalid : List.of(
                token("user", "agent.write", ISSUER, "other", valid, rsa),
                token("user", "agent.write", "https://other.example.test", AUDIENCE, valid, rsa),
                token("user", "agent.write", ISSUER, AUDIENCE, Instant.now().minusSeconds(600), rsa),
                token("user", "agent.write", ISSUER, AUDIENCE, valid, new RSAKeyGenerator(2048).generate()))) {
            var rejected = create(key, "Agent", invalid);
            assertResult(rejected, 401, "UNAUTHENTICATED");
            assertThat(rejected.getResponse().getHeader("WWW-Authenticate")).startsWith("Bearer");
        }
        assertResult(create(key, "Agent", null), 401, "UNAUTHENTICATED");
        assertResult(create(key, "Agent", token("reader", null, ISSUER, AUDIENCE, valid, rsa)), 403, "FORBIDDEN");
        assertResult(create(key, "Agent", token("reader", "agent.read", ISSUER, AUDIENCE, valid, rsa)), 403, "FORBIDDEN");
        assertResult(create(key, " ", writer("owner")), 400, "VALIDATION_FAILED");
        assertThat(rowCount(key)).isZero();
    }

    private static Map<String, String> serverEnvironment() {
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
        var environment = new HashMap<>(serverEnvironment());
        environment.put("AGENT_DB_URL", "jdbc:mysql://127.0.0.1:1/unavailable_test?connectTimeout=1000");
        PackagedAdminServer.assertStartupFailure(directory, environment, "CommunicationsException");
    }

    @Test
    void changedMigrationPreventsStartup(@TempDir Path directory) throws Exception {
        // Compare against the applied migration without altering the test database's schema or history.
        Path migrations = Files.createDirectory(directory.resolve("migrations"));
        Files.writeString(migrations.resolve("V1__create_agent.sql"), "SELECT 1;");
        var environment = new HashMap<>(serverEnvironment());
        environment.put("SPRING_FLYWAY_LOCATIONS", "filesystem:" + migrations);
        PackagedAdminServer.assertStartupFailure(directory, environment, "Migration checksum mismatch");
    }

    @Test
    void packagedAdminUsesExternalPrefixAndTheSameDatabaseContract(@TempDir Path workingDirectory) throws Exception {
        try (var server = new PackagedAdminServer(workingDirectory, serverEnvironment());
             var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            URI base = server.awaitAddress();
            var health = HttpRequest.newBuilder(base.resolve("/actuator/health/readiness"))
                    .timeout(Duration.ofSeconds(10)).GET().build();
            awaitReadiness(client, health);

            String key = UUID.randomUUID().toString();
            String access = writer("packaged-admin-owner");
            URI endpoint = base.resolve("/edge/assistants/admin/agents");
            assertRoutingFailures(client, endpoint, access, key);
            var post = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + access)
                    .header("Content-Type", "application/json").header("Idempotency-Key", key)
                    .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"Packaged Admin\"}")).build();
            var response = client.send(post, HttpResponse.BodyHandlers.ofString());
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

        for (String accept : List.of("text/plain", "*/*, application/json;q=0")) {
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

    private int rowCount(String key) {
        return sql.queryForObject("SELECT COUNT(*) FROM agent WHERE creation_key = ?", Integer.class, key);
    }
}
