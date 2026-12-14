package com.example.platform.modules.transactiondemo;

import com.example.platform.IsolatedTestContextLoader;
import com.example.platform.PlatformApplication;
import com.example.platform.support.TestIssuer;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.context.support.StandardServletEnvironment;
import tools.jackson.databind.ObjectMapper;

import static com.example.platform.support.ExampleIntegrationSupport.databaseUrl;
import static com.example.platform.support.ExampleIntegrationSupport.required;

/** Independent HTTP listener, Spring context and connection pool per node. */
final class OrderNode implements AutoCloseable {
    final ConfigurableApplicationContext context;
    final HikariDataSource pool;
    final JdbcTemplate sql;
    private final URI endpoint;
    private final String token;
    private final HttpClient client;

    OrderNode(TestIssuer issuer) throws Exception {
        token = issuer.token("test-buyer", "order.write", TestIssuer.ISSUER, TestIssuer.AUDIENCE,
                Instant.now().plusSeconds(300));
        var environment = new StandardServletEnvironment();
        IsolatedTestContextLoader.isolate(environment);
        TestPropertyValues.of(
                "spring.profiles.active=transaction-demo",
                "spring.datasource.url=" + databaseUrl(),
                "spring.datasource.username=" + required("AGENT_TEST_DB_USERNAME"),
                "spring.datasource.password=" + required("AGENT_TEST_DB_PASSWORD"),
                "spring.datasource.hikari.maximum-pool-size=2",
                "spring.datasource.hikari.connection-timeout=2000",
                "spring.datasource.hikari.validation-timeout=1000",
                "admin.security.issuer=" + TestIssuer.ISSUER,
                "admin.security.audience=" + TestIssuer.AUDIENCE,
                "admin.security.jwk-set-uri=" + issuer.keysUrl(),
                "server.address=127.0.0.1", "server.port=0",
                "spring.lifecycle.timeout-per-shutdown-phase=20s"
        ).applyTo(environment);
        var application = new SpringApplication(PlatformApplication.class);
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
