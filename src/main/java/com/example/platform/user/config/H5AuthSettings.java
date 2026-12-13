package com.example.platform.user.config;

import com.example.platform.infrastructure.RedisNamespace;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("h5-auth")
public record H5AuthSettings(String issuer, String audience, String privateKey, String publicKey,
                             String redisNamespace, boolean allowInsecureLoopbackCookie) {
    public static final String PROFILE = "h5-auth";
    public static final Duration ACCESS_TTL = Duration.ofMinutes(5);
    public static final Duration SESSION_TTL = Duration.ofDays(7);

    public H5AuthSettings {
        if (issuer == null || issuer.isBlank() || audience == null || audience.isBlank()
                || privateKey == null || !privateKey.startsWith("file:")
                || publicKey == null || !publicKey.startsWith("file:")
                || !RedisNamespace.isValid(redisNamespace)) {
            throw new IllegalArgumentException("H5 auth requires issuer, audience, file-based keys and a Redis namespace");
        }
    }
}
