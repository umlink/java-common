package com.example.platform.chat.config;

import com.example.platform.infrastructure.RedisNamespace;
import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("chat")
public record ChatSettings(String redisNamespace, String modelUrl, String model, String apiKey,
                           int modelImageBudget, boolean modelTextFiles, boolean modelDeepseekFiles,
                           String systemPrompt, boolean requireHardQuota, int generationSlots,
                           int pendingSlots, int queueSeconds, int subscribers, int perOwnerRuns, int perOwnerStreams,
                           int requestsPerMinute, int uploadsPerMinute, int uploadSlots, int imageDecoders,
                           int attachmentSlots, int maxInputBytes, Integer contextTokens, Integer maxOutputTokens,
                           int maxOutputBytes, int maxHistoryScan, int recoveryReaders,
                           Duration generationTimeout, Duration modelIdle, Duration streamTimeout) {
    public static final String PROFILE = "chat";
    public static final int LEASE_SECONDS = 30;
    public static final int RENEW_SECONDS = 10;
    public static final int SNAPSHOT_MILLIS = 2000;
    public static final int BATCH_MILLIS = 100;
    public static final int BATCH_BYTES = 1024;
    public static final int STREAM_ENTRIES = 512;
    public static final int ACTIVE_TTL_SECONDS = 600;
    public static final int DONE_TTL_SECONDS = 120;
    public static final int OTHER_TTL_SECONDS = 60;
    public static final int BLOCK_READ_MILLIS = 3000;
    public static final int HEARTBEAT_SECONDS = 15;
    public static final int BUFFER_FRAMES = 128;
    public static final int BUFFER_BYTES = 256 * 1024;
    public static final int REAP_BATCH = 100;
    public static final int MAX_PAGE = 100;
    public static final int MAX_TITLE_CODE_POINTS = 120;

    public ChatSettings {
        if (!RedisNamespace.isValid(redisNamespace)) {
            throw new IllegalArgumentException("chat.redis-namespace must identify this deployment");
        }
        URI uri = URI.create(modelUrl);
        boolean local = "127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost());
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null
                || !("https".equals(uri.getScheme()) || local && "http".equals(uri.getScheme()))) {
            throw new IllegalArgumentException("chat.model-url must be HTTPS except for loopback tests");
        }
        if (model == null || model.isBlank() || apiKey == null || modelImageBudget < 0
                || generationSlots < 1 || pendingSlots < 1 || subscribers < 1 || perOwnerRuns < 1
                || perOwnerStreams < 1 || requestsPerMinute < 1 || maxInputBytes < 1
                || uploadsPerMinute < 1 || uploadSlots < 1 || imageDecoders < 1 || attachmentSlots < 1
                || maxOutputBytes < 1024
                || maxHistoryScan < 1 || recoveryReaders < 1
                || queueSeconds < 1 || !positive(generationTimeout)
                || generationTimeout.toSeconds() >= ACTIVE_TTL_SECONDS - queueSeconds
                || !positive(modelIdle) || !positive(streamTimeout) || streamTimeout.toHours() >= 4) {
            throw new IllegalArgumentException("Invalid chat model or capacity settings");
        }
        systemPrompt = systemPrompt == null ? "" : systemPrompt;
    }

    private static boolean positive(Duration value) {
        return value != null && value.toMillis() > 0;
    }

    @Override
    public String toString() {
        return "ChatSettings[redisNamespace=" + redisNamespace + ", model=" + model + "]";
    }
}
