package com.example.platform.chat.redis;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import java.time.Duration;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

@Component
@Profile(ChatSettings.PROFILE)
public class RedisChatQuota {
    private enum Quota {
        GENERATION("generation", "rate"),
        COMPACTION("compaction", "compaction-rate"),
        SUBSCRIPTION("subscription", null),
        UPLOAD("upload", null);

        private final String slot;
        private final String rate;

        Quota(String slot, String rate) {
            this.slot = slot;
            this.rate = rate;
        }
    }

    private static final DefaultRedisScript<Long> RESERVE = new DefaultRedisScript<>("""
            local t = redis.call('TIME')
            local now = t[1] * 1000 + math.floor(t[2] / 1000)
            redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now)
            if redis.call('ZCARD', KEYS[1]) >= tonumber(ARGV[2]) then return 0 end
            local ttl = tonumber(ARGV[3])
            if #KEYS == 2 then
              redis.call('ZREMRANGEBYSCORE', KEYS[2], '-inf', now)
              if redis.call('ZCARD', KEYS[2]) >= tonumber(ARGV[4]) then return 0 end
              redis.call('ZADD', KEYS[2], now + 60000, ARGV[1])
              redis.call('PEXPIRE', KEYS[2], 60001)
            end
            redis.call('ZADD', KEYS[1], now + ttl, ARGV[1])
            local current = redis.call('PTTL', KEYS[1])
            if current < ttl then redis.call('PEXPIRE', KEYS[1], ttl + 1000) end
            return 1
            """, Long.class);
    // Other reservations can keep the key alive long after this member has expired.
    private static final DefaultRedisScript<Boolean> RESERVED = new DefaultRedisScript<>("""
            local untilMs = redis.call('ZSCORE', KEYS[1], ARGV[1])
            if not untilMs then return false end
            local t = redis.call('TIME')
            return tonumber(untilMs) > t[1] * 1000 + math.floor(t[2] / 1000)
            """, Boolean.class);
    private static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>("""
            redis.call('ZREM', KEYS[1], ARGV[1])
            if ARGV[2] == 'true' then redis.call('ZREM', KEYS[2], ARGV[1]) end
            return 1
            """, Long.class);
    private final StringRedisTemplate redis;
    private final ChatSettings settings;
    private final String prefix;

    public RedisChatQuota(StringRedisTemplate redis, ChatSettings settings) {
        this.redis = redis;
        this.settings = settings;
        this.prefix = settings.redisNamespace() + ":chat:v13:";
    }

    public void limitUploads(String owner) {
        reserve(owner, java.util.UUID.randomUUID().toString(), settings.uploadsPerMinute(), 60_000, Quota.UPLOAD);
    }

    public void reserveRun(String owner, String id) {
        long ttl = Duration.ofSeconds(settings.queueSeconds() + 15).plus(settings.generationTimeout()).toMillis();
        reserve(owner, id, settings.perOwnerRuns(), ttl, Quota.GENERATION);
    }

    public void reserveCompaction(String owner, String id, long ttl) {
        reserve(owner, id, 2, ttl, Quota.COMPACTION);
    }

    public void releaseCompaction(String owner, String id, boolean unused) {
        release(owner, id, Quota.COMPACTION, unused);
    }

    public void reserveSubscription(String owner, String id, long ttl) {
        reserve(owner, id, settings.perOwnerStreams(), ttl, Quota.SUBSCRIPTION);
    }

    private void reserve(String owner, String id, int max, long ttl, Quota quota) {
        // The deployment gate is not in the account hash slot; the worker rechecks before the call.
        if ((quota == Quota.GENERATION || quota == Quota.COMPACTION) && !admissionOpen()) {
            throw new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE);
        }
        Long result;
        try {
            result = redis.execute(RESERVE, quotaKeys(owner, quota), id,
                    Integer.toString(max), Long.toString(ttl), Integer.toString(settings.requestsPerMinute()));
        } catch (DataAccessException ex) {
            result = null;
        }
        if (result == null || result < 0) {
            // A lost reply may leave this unused reservation in Redis. Uploads count attempts.
            if (quota != Quota.UPLOAD) release(owner, id, quota, quota.rate != null);
            throw new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE);
        }
        if (result == 0) throw new ChatFailure(ChatError.TOO_MANY_REQUESTS);
    }

    private boolean admissionOpen() {
        try {
            String gateValue = redis.opsForValue().get(prefix + "admission");
            return !"PAUSED".equals(gateValue) && (!settings.requireHardQuota() || "OPEN".equals(gateValue));
        } catch (DataAccessException ex) {
            return false;
        }
    }

    public boolean mayStartRun(String owner, String id) {
        return mayStart(owner, id, Quota.GENERATION);
    }

    public boolean mayStartCompaction(String owner, String id) {
        return mayStart(owner, id, Quota.COMPACTION);
    }

    private boolean mayStart(String owner, String id, Quota quota) {
        try {
            return admissionOpen() && Boolean.TRUE.equals(redis.execute(RESERVED, List.of(account(owner, quota.slot)), id));
        } catch (DataAccessException ex) {
            return false;
        }
    }

    public void releaseRun(String owner, String id, boolean releaseFrequency) {
        release(owner, id, Quota.GENERATION, releaseFrequency);
    }

    public void releaseSubscription(String owner, String id) {
        release(owner, id, Quota.SUBSCRIPTION, false);
    }

    private void release(String owner, String id, Quota quota, boolean releaseFrequency) {
        try {
            redis.execute(RELEASE, quotaKeys(owner, quota), id, Boolean.toString(releaseFrequency));
        } catch (DataAccessException ignored) {
            // The reservation expires even if Redis is unavailable during cleanup.
        }
    }

    private String account(String owner, String suffix) {
        return prefix + "account:{" + owner + "}:" + suffix;
    }

    private List<String> quotaKeys(String owner, Quota quota) {
        String slot = account(owner, quota.slot);
        return quota.rate == null ? List.of(slot) : List.of(slot, account(owner, quota.rate));
    }
}
