package com.example.platform.admin;

import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.context.support.StandardServletEnvironment;
import tools.jackson.databind.ObjectMapper;

import static com.example.platform.admin.AdminIntegrationSupport.databaseUrl;
import static com.example.platform.admin.AdminIntegrationSupport.required;

/** Independent HTTP listener, Spring context and connection pool per node. */
final class OrderNode implements AutoCloseable {
    final ConfigurableApplicationContext context;
    final HikariDataSource pool;
    final JdbcTemplate sql;
    private final URI endpoint;
    private final String token;
    private final HttpClient client;

    static String buyerToken(TestJwksServer issuer) throws Exception {
        var signingKey = new RSAKeyGenerator(2048).keyID("integration").generate();
        issuer.publish(signingKey);
        return AdminIntegrationSupport.token("test-buyer", "order.write",
                AdminIntegrationSupport.ISSUER, AdminIntegrationSupport.AUDIENCE, Instant.now().plusSeconds(300), signingKey);
    }

    OrderNode(TestJwksServer issuer, String token) throws Exception {
        this.token = token;
        var environment = new StandardServletEnvironment();
        var sources = environment.getPropertySources();
        sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        TestPropertyValues.of(
                "spring.config.location=classpath:/",
                "admin.security.allow-http-loopback=true",
                "spring.profiles.active=transaction-demo",
                "spring.datasource.url=" + databaseUrl(),
                "spring.datasource.username=" + required("AGENT_TEST_DB_USERNAME"),
                "spring.datasource.password=" + required("AGENT_TEST_DB_PASSWORD"),
                "spring.datasource.hikari.maximum-pool-size=2",
                "spring.datasource.hikari.connection-timeout=2000",
                "spring.datasource.hikari.validation-timeout=1000",
                "admin.security.issuer=" + AdminIntegrationSupport.ISSUER,
                "admin.security.audience=" + AdminIntegrationSupport.AUDIENCE,
                "admin.security.jwk-set-uri=" + issuer.uri(),
                "server.address=127.0.0.1", "server.port=0",
                "spring.lifecycle.timeout-per-shutdown-phase=20s"
        ).applyTo(environment);
        var application = new SpringApplication(AdminApplication.class);
        application.setEnvironment(environment);
        application.setRegisterShutdownHook(false);
        context = application.run();
        pool = context.getBean(HikariDataSource.class);
        sql = context.getBean(JdbcTemplate.class);
        String port = context.getEnvironment().getRequiredProperty("local.server.port");
        endpoint = URI.create("http://127.0.0.1:" + port + "/api/transaction/admin/orders");
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    }

    boolean listenerStopped() {
        try (var connection = new Socket()) {
            connection.connect(new InetSocketAddress(endpoint.getHost(), endpoint.getPort()), 1000);
            return false;
        } catch (ConnectException refused) {
            return true;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    String stock(int quantity) {
        String sku = UUID.randomUUID().toString().replace("-", "");
        sql.update("INSERT INTO demo_inventory (sku, available) VALUES (?, ?)", sku, quantity);
        return sku;
    }

    int available(String sku) {
        return sql.queryForObject("SELECT available FROM demo_inventory WHERE sku = ?", Integer.class, sku);
    }

    HttpResponse<String> place(String sku, String key) throws Exception {
        var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + token).header("Idempotency-Key", key)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""
                        {"sku":"%s","quantity":1}
                        """.formatted(sku))).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    String orderId(HttpResponse<String> response) {
        return context.getBean(ObjectMapper.class).readTree(response.body()).path("data").path("id").asString();
    }

    @Override
    public void close() {
        client.close();
        context.close();
    }
}
