package com.example.platform.infrastructure.storage.s3;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("platform.storage")
record S3Properties(String prefix, @DefaultValue("15s") Duration timeout, URI endpoint, URI publicEndpoint,
                    String bucket, String region, String accessKeyId, String secretAccessKey) {
    S3Properties {
        if (publicEndpoint == null) {
            publicEndpoint = endpoint;
        }
        if (!validOrigin(endpoint) || !validOrigin(publicEndpoint)) {
            throw new IllegalArgumentException("Storage requires HTTPS origins or HTTP on 127.0.0.1 for local tests");
        }
        if (prefix == null || !prefix.matches("[a-zA-Z0-9_-]{1,100}")) {
            throw new IllegalArgumentException("Expected a single platform.storage.prefix segment");
        }
        if (bucket == null || !bucket.matches("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]") || bucket.contains("..")) {
            throw new IllegalArgumentException("Invalid platform.storage.bucket");
        }
        if (!timeout.isPositive()) {
            throw new IllegalArgumentException("Expected a positive platform.storage.timeout");
        }
        if (region == null || region.isBlank()) {
            throw new IllegalArgumentException("Missing platform.storage.region");
        }
        if (accessKeyId == null || accessKeyId.isBlank() || secretAccessKey == null || secretAccessKey.isBlank()) {
            throw new IllegalArgumentException("Missing platform.storage credentials");
        }
    }

    private static boolean validOrigin(URI uri) {
        if (uri == null || uri.getHost() == null || uri.getPort() == 0 || uri.getPort() > 65535) {
            return false;
        }
        if (uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !uri.getRawPath().isEmpty() && !uri.getRawPath().equals("/")) {
            return false;
        }
        return "https".equalsIgnoreCase(uri.getScheme())
                || "http".equalsIgnoreCase(uri.getScheme()) && "127.0.0.1".equals(uri.getHost());
    }

    @Override
    public String toString() {
        return "S3Properties[redacted]";
    }
}
