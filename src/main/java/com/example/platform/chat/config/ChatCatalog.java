package com.example.platform.chat.config;

import com.example.platform.chat.domain.ChatOutputType;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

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
                         boolean images, boolean textFiles, boolean deepseekFiles, boolean completionTokens, int imageBudget,
                         @DefaultValue("text") ChatOutputType outputType) {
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
            if (deepseekFiles && (!textFiles || !uri.getPath().endsWith("/chat/completions") || uri.getQuery() != null)) {
                throw new IllegalArgumentException("DeepSeek Files requires text files and a Chat Completions endpoint");
            }
            if (outputType == ChatOutputType.IMAGE && (images || textFiles || !efforts.isEmpty() || uri.getQuery() != null)) {
                throw new IllegalArgumentException("Image generation requires a dedicated output target");
            }
            if (!List.of("none", "minimal", "low", "medium", "high", "xhigh", "max").containsAll(efforts)) {
                throw new IllegalArgumentException("Unknown reasoning effort");
            }
        }
        @Override public String toString() { return "Target[" + provider + "]"; }
    }

    public record Storage(String bucket, String region, URI endpoint, URI domain, String prefix,
                          String accessKeyId, String accessKeySecret, @DefaultValue("15s") Duration timeout) {
        public Storage {
            if (!origin(endpoint, true) || !origin(domain, false)
                    || bucket == null || !bucket.matches("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]")
                    || region == null || region.isBlank() || prefix == null || !prefix.matches("[a-zA-Z0-9_-]{1,100}")
                    || accessKeyId == null || accessKeyId.isBlank() || accessKeySecret == null || accessKeySecret.isBlank()
                    || !timeout.isPositive()) {
                throw new IllegalArgumentException("Invalid chat S3 configuration");
            }
        }

        // Only the private Compose hop and loopback tests may use plain HTTP.
        private static boolean origin(URI uri, boolean internal) {
            if (uri == null || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                    || uri.getFragment() != null || !uri.getPath().isEmpty() && !uri.getPath().equals("/")) return false;
            return "https".equals(uri.getScheme()) || internal && "http".equals(uri.getScheme())
                    && List.of("rustfs", "localhost", "127.0.0.1").contains(uri.getHost());
        }

        @Override public String toString() { return "Storage[private]"; }
    }
}
