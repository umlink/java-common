package com.example.platform.chat.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("chat.compaction")
public record CompactionSettings(boolean enabled, boolean automatic, @DefaultValue("85") int triggerPercent,
                                 @DefaultValue("40") int targetPercent, @DefaultValue("2048") int maxSummaryTokens,
                                 @DefaultValue("30s") Duration timeout) {
    public CompactionSettings {
        if (targetPercent < 1 || targetPercent >= triggerPercent || triggerPercent > 100
                || maxSummaryTokens < 1 || timeout.toMillis() < 1 || timeout.compareTo(Duration.ofMinutes(5)) > 0) {
            throw new IllegalArgumentException("Invalid chat.compaction settings");
        }
    }
}
