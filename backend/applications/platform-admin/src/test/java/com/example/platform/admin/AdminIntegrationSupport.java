package com.example.platform.admin;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.io.IOException;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.Date;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = {AdminApplication.class, AdminIntegrationSupport.IssuerConfig.class},
        properties = "spring.config.location=classpath:/")
@AutoConfigureMockMvc
public abstract class AdminIntegrationSupport {
    protected static final String ISSUER = "https://issuer.example.test";
    protected static final String AUDIENCE = "agent-api";

    @Autowired protected MockMvc mvc;
    @Autowired protected JdbcTemplate sql;
    @Autowired protected ObjectMapper json;
    @Autowired protected RSAKey rsa;

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry config) throws Exception {
        String url = databaseUrl();
        config.add("spring.datasource.url", () -> url);
        config.add("admin.database.required-url", () -> url);
        config.add("spring.datasource.username", () -> required("AGENT_TEST_DB_USERNAME"));
        config.add("spring.datasource.password", () -> required("AGENT_TEST_DB_PASSWORD"));
    }

    static String databaseUrl() throws Exception {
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
        return url;
    }

    protected static String required(String variable) {
        String value = System.getenv(variable);
        if (value == null) {
            throw new IllegalArgumentException("Set " + variable + " for the dedicated integration database");
        }
        return value;
    }

    // All integration classes reuse the cached context. The issuer must live as long as its decoder.
    @TestConfiguration(proxyBeanMethods = false)
    static class IssuerConfig {
        @Bean
        RSAKey signingKey() throws Exception {
            return new RSAKeyGenerator(2048).keyID("integration").generate();
        }

        @Bean(destroyMethod = "close")
        TestJwksServer jwksServer(RSAKey key) throws IOException {
            var server = new TestJwksServer();
            server.publish(key);
            return server;
        }

        @Bean
        DynamicPropertyRegistrar issuerProperties(TestJwksServer jwks) {
            return config -> {
                config.add("admin.security.allow-http-loopback", () -> true);
                config.add("admin.security.issuer", () -> ISSUER);
                config.add("admin.security.audience", () -> AUDIENCE);
                config.add("admin.security.jwk-set-uri", jwks::uri);
            };
        }
    }

    protected String issue(String subject, String scope) throws Exception {
        return token(subject, scope, ISSUER, AUDIENCE, Instant.now().plusSeconds(300), rsa);
    }

    protected static String token(String subject, String scope, String issuer, String audience, Instant expires, RSAKey signingKey)
            throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(issuer).subject(subject).audience(audience)
                .claim("scope", scope).expirationTime(Date.from(expires)).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("integration").build(), claims);
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }
}
