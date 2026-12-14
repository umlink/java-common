package com.example.platform.chat.storage;

import java.net.URI;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("chat.catalog.storage")
public record S3Settings(String bucket, String region, URI endpoint, URI domain, String accessKeyId,
                         String accessKeySecret, boolean allowInsecureHttp) {
    public S3Settings {
        if (!origin(endpoint, true, false) || !origin(domain, false, allowInsecureHttp)
                || bucket == null || !bucket.matches("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]")
                || region == null || region.isBlank() || accessKeyId == null || accessKeyId.isBlank()
                || accessKeySecret == null || accessKeySecret.isBlank()) {
            throw new IllegalArgumentException("Invalid chat S3 configuration");
        }
    }

    // Public HTTP requires an explicit deployment opt-in. The private hop stays restricted.
    private static boolean origin(URI uri, boolean internal, boolean allowInsecureHttp) {
        if (uri == null || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                || uri.getFragment() != null || !uri.getPath().isEmpty() && !uri.getPath().equals("/")) return false;
        return "https".equals(uri.getScheme()) || "http".equals(uri.getScheme())
                && (allowInsecureHttp || internal && List.of("rustfs", "localhost", "127.0.0.1").contains(uri.getHost()));
    }

    @Override public String toString() { return "S3Settings[private]"; }
}
