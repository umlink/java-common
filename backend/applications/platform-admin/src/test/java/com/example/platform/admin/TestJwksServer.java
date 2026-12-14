package com.example.platform.admin;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Local issuer for decoder and packaged application tests. Only a public key is ever served. */
public final class TestJwksServer implements AutoCloseable {
    private final HttpServer server;
    private volatile byte[] keys;
    private final CountDownLatch resume = new CountDownLatch(1);
    private volatile boolean paused;
    private volatile boolean waiting;

    public TestJwksServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/keys", exchange -> {
            try (exchange) {
                if (paused) {
                    waiting = true;
                    try {
                        resume.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        return;
                    } finally {
                        waiting = false;
                    }
                }
                byte[] body = keys;
                if (body == null) {
                    exchange.sendResponseHeaders(503, -1);
                    return;
                }
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
    }

    public String uri() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/keys";
    }

    public void publish(RSAKey key) {
        keys = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
    }

    public void unavailable() {
        keys = null;
    }

    public void pause() {
        paused = true;
    }

    public boolean waiting() {
        return waiting;
    }

    public void resume() {
        paused = false;
        resume.countDown();
    }

    @Override
    public void close() {
        resume();
        server.stop(0);
    }
}
