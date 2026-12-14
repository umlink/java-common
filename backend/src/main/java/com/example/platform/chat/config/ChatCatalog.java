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
                         Integer contextTokens, Integer maxOutputTokens,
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

        public boolean officialDeepSeek() {
            return "api.deepseek.com".equalsIgnoreCase(URI.create(url).getHost())
                    && ("deepseek-flash".equals(model) || "deepseek-v4-pro".equals(model));
        }

        public int defaultContextTokens() {
            return officialDeepSeek() ? 1_048_576 : 16_384;
        }

        public Limits limits(ChatSettings settings) {
            Integer context = contextTokens != null ? contextTokens : settings.contextTokens();
            Integer output = maxOutputTokens != null ? maxOutputTokens : settings.maxOutputTokens();
            return new Limits(context != null ? context : defaultContextTokens(), output);
        }

        @Override public String toString() { return "Target[" + provider + "]"; }
    }

    public record Limits(int contextTokens, Integer maxOutputTokens) {
        public Limits {
            if (contextTokens < 2 || maxOutputTokens != null && (maxOutputTokens < 1 || contextTokens <= maxOutputTokens)) {
                throw new IllegalArgumentException("Invalid chat token limits");
            }
        }

        // Reserve room for a reply locally without imposing a cap on the provider.
        public int outputReserve() {
            return maxOutputTokens != null ? maxOutputTokens : Math.max(1, contextTokens / 8);
        }
    }

    public record Storage(String prefix, @DefaultValue("15s") Duration timeout) {
        public Storage {
            if (prefix == null || !prefix.matches("[a-zA-Z0-9_-]{1,100}") || !timeout.isPositive()) {
                throw new IllegalArgumentException("Invalid chat storage prefix or timeout");
            }
        }
    }
}
