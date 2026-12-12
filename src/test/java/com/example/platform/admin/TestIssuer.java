package com.example.platform.admin;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.springframework.test.context.DynamicPropertyRegistry;

/** Local signing keys and a loopback JWKS endpoint, owned by the test application context. */
final class TestIssuer implements DynamicPropertyRegistrar, AutoCloseable {
    static final String ISSUER = "https://issuer.example.test";
    static final String AUDIENCE = "agent-api";
    private final RSAKey rsa;
    private final HttpServer jwks;
    private volatile boolean available = true;

    TestIssuer() throws Exception {
        rsa = new RSAKeyGenerator(2048).keyID("integration").generate();
        byte[] keys = new JWKSet(rsa.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        jwks = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        jwks.createContext("/keys", exchange -> {
            try (exchange) {
                if (!available) {
                    exchange.sendResponseHeaders(503, -1);
                    return;
                }
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, keys.length);
                exchange.getResponseBody().write(keys);
            }
        });
        jwks.start();
    }

    @Override
    public void accept(DynamicPropertyRegistry registry) {
        registry.add("agent.security.issuer", () -> ISSUER);
        registry.add("agent.security.audience", () -> AUDIENCE);
        registry.add("agent.security.jwk-set-uri", this::keysUrl);
    }

    String keysUrl() {
        return "http://127.0.0.1:" + jwks.getAddress().getPort() + "/keys";
    }

    void setAvailable(boolean available) {
        this.available = available;
    }

    String writer(String subject) throws Exception {
        return token(subject, "agent.write", ISSUER, AUDIENCE, Instant.now().plusSeconds(300));
    }

    String token(String subject, String scope, String issuer, String audience, Instant expires) throws Exception {
        return sign(subject, scope, issuer, audience, expires, rsa);
    }

    static String sign(String subject, String scope, String issuer, String audience, Instant expires, RSAKey signingKey)
            throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(issuer).subject(subject).audience(audience)
                .claim("scope", scope).expirationTime(expires == null ? null : Date.from(expires)).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(), claims);
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }

    @Override
    public void close() {
        jwks.stop(0);
    }
}
