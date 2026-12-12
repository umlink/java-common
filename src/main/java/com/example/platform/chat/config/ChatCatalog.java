package com.example.platform.chat.config;

import java.net.URI;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("chat.catalog")
public record ChatCatalog(Map<String, Target> targets, String defaultProvider, boolean allowProviderSwitch,
                          Storage storage) {
    public ChatCatalog {
        targets = targets == null ? Map.of() : Map.copyOf(targets);
        defaultProvider = defaultProvider == null ? "default" : defaultProvider;
        if (defaultProvider.isBlank() || defaultProvider.length() > 80 || targets.containsKey("default")) {
            throw new IllegalArgumentException("Invalid chat.catalog default");
        }
    }

    public record Target(String url, String apiKey, String model, String provider, List<String> efforts,
                         boolean images, boolean textFiles, boolean completionTokens, int imageBudget) {
        public Target {
            URI uri = URI.create(url);
            boolean local = "127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost());
            if (uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null
                    || !("https".equals(uri.getScheme()) || local && "http".equals(uri.getScheme()))
                    || model == null || model.isBlank() || provider == null || provider.isBlank()
                    || provider.length() > 80 || (images && imageBudget < 1)) {
                throw new IllegalArgumentException("Invalid chat model target");
            }
            apiKey = apiKey == null ? "" : apiKey;
            efforts = efforts == null ? List.of() : List.copyOf(efforts);
            if (!List.of("none", "minimal", "low", "medium", "high", "xhigh", "max").containsAll(efforts)) {
                throw new IllegalArgumentException("Unknown reasoning effort");
            }
        }
        @Override public String toString() { return "Target[" + provider + "]"; }
    }

    public record Storage(String bucket, String region, String endpoint, String domain, String prefix,
                          String accessKeyId, String accessKeySecret) {
        public Storage {
            if (!endpoint.startsWith("https://") || !domain.startsWith("https://")
                    || bucket.isBlank() || region.isBlank() || !prefix.matches("[a-zA-Z0-9_-]+")
                    || accessKeyId.isBlank() || accessKeySecret.isBlank()) {
                throw new IllegalArgumentException("Invalid chat OSS configuration");
            }
        }
        @Override public String toString() { return "Storage[private]"; }
    }
}
