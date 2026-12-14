package com.example.platform.support;

import com.nimbusds.jose.JOSEException;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.springframework.test.context.DynamicPropertyRegistry;

/** Local signing keys and a loopback JWKS endpoint, owned by the test application context. */
public final class TestIssuer implements DynamicPropertyRegistrar, AutoCloseable {
    public static final String ISSUER = "https://issuer.example.test";
    public static final String AUDIENCE = "agent-api";
    public enum Outage { HTTP_503, SLOW_RESPONSE }

    private volatile RSAKey rsa;
    private final HttpServer jwks;
    private final CountDownLatch resumed = new CountDownLatch(1);
    private volatile Outage outage;
    private volatile boolean responsePending;

    public TestIssuer() throws Exception {
        rsa = new RSAKeyGenerator(2048).keyID("integration").generate();
        jwks = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        jwks.createContext("/keys", exchange -> {
            try (exchange) {
                if (outage == Outage.HTTP_503) {
                    exchange.sendResponseHeaders(503, -1);
                    return;
                }
                if (outage == Outage.SLOW_RESPONSE) {
                    responsePending = true;
                    try {
                        // A client that fails to time out receives real keys and fails the outage assertion.
                        resumed.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        return;
                    } finally {
                        responsePending = false;
                    }
                }
                byte[] keys = new JWKSet(rsa.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, keys.length);
                exchange.getResponseBody().write(keys);
            }
        });
        jwks.start();
    }

    @Override
    public void accept(DynamicPropertyRegistry registry) {
        registry.add("admin.security.issuer", () -> ISSUER);
        registry.add("admin.security.audience", () -> AUDIENCE);
        registry.add("admin.security.jwk-set-uri", this::keysUrl);
    }

    public String keysUrl() {
        return "http://127.0.0.1:" + jwks.getAddress().getPort() + "/keys";
    }

    public void rotateKey() throws JOSEException {
        rsa = new RSAKeyGenerator(2048).keyID("rotated").generate();
    }

    public void fail(Outage outage) {
        this.outage = outage;
    }

    public boolean responsePending() {
        return responsePending;
    }

    public void recover() {
        outage = null;
        resumed.countDown();
    }

    public String writer(String subject) throws Exception {
        return token(subject, "agent.write", ISSUER, AUDIENCE, Instant.now().plusSeconds(300));
    }

    public String token(String subject, String scope, String issuer, String audience, Instant expires) throws Exception {
        return sign(subject, scope, issuer, audience, expires, rsa);
    }

    public static String sign(String subject, String scope, String issuer, String audience, Instant expires, RSAKey signingKey)
            throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(issuer).subject(subject).audience(audience)
                .claim("scope", scope).expirationTime(expires == null ? null : Date.from(expires)).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(), claims);
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }

    @Override
    public void close() {
        recover();
        jwks.stop(0);
    }
}
