package com.example.platform.chat.service;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Finalized;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.stream.ByteRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

@Component
@Profile(ChatSettings.PROFILE)
public class ChatRedis {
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

    private static final DefaultRedisScript<String> APPEND = new DefaultRedisScript<>("""
            local id = redis.call('XADD', KEYS[1], 'MAXLEN', '=', ARGV[1], ARGV[2],
                                  'type', ARGV[4], 'text', ARGV[5], 'status', ARGV[6], 'error', ARGV[7])
            redis.call('EXPIRE', KEYS[1], ARGV[3])
            return id
            """, String.class);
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
    private final RedisConnectionFactory factory;
    private final ChatSettings settings;
    private final String prefix;

    public ChatRedis(StringRedisTemplate redis, RedisConnectionFactory factory, ChatSettings settings) {
        this.redis = redis;
        this.factory = factory;
        this.settings = settings;
        this.prefix = settings.redisNamespace() + ":chat:v13:";
    }

    public void limitUploads(String owner) {
        reserve(owner, java.util.UUID.randomUUID().toString(), settings.uploadsPerMinute(), 60_000, Quota.UPLOAD);
    }

    public void reserveRun(String owner, String id) {
        long ttl = Duration.ofSeconds(ChatSettings.QUEUE_SECONDS + 15).plus(settings.generationTimeout()).toMillis();
        reserve(owner, id, settings.perOwnerRuns(), ttl, Quota.GENERATION);
    }

    void reserveCompaction(String owner, String id, long ttl) {
        reserve(owner, id, 2, ttl, Quota.COMPACTION);
    }

    void releaseCompaction(String owner, String id, boolean unused) {
        release(owner, id, Quota.COMPACTION, unused);
    }

    public void reserveSubscription(String owner, String id, long ttl) {
        reserve(owner, id, settings.perOwnerStreams(), ttl, Quota.SUBSCRIPTION);
    }

    private void reserve(String owner, String id, int max, long ttl, Quota quota) {
        try {
            // The deployment gate is not in the account hash slot; the worker rechecks before the call.
            if ((quota == Quota.GENERATION || quota == Quota.COMPACTION) && !admissionOpen()) {
                throw new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE);
            }
            var result = redis.execute(RESERVE, quotaKeys(owner, quota), id,
                    Integer.toString(max), Long.toString(ttl), Integer.toString(settings.requestsPerMinute()));
            if (result == null || result < 0) {
                throw new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE);
            }
            if (result == 0) {
                throw new ChatFailure(ChatError.TOO_MANY_REQUESTS);
            }
        } catch (DataAccessException ex) {
            throw new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE);
        }
    }

    private boolean admissionOpen() {
        String gateValue = redis.opsForValue().get(prefix + "admission");
        return !"PAUSED".equals(gateValue) && (!settings.requireHardQuota() || "OPEN".equals(gateValue));
    }

    boolean mayStartRun(String owner, String id) {
        return mayStart(owner, id, Quota.GENERATION);
    }

    boolean mayStartCompaction(String owner, String id) {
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

    public void delta(String id, long seq, String text) {
        append(id, seq + "-0", ChatSettings.ACTIVE_TTL_SECONDS, "delta", text, "", "");
    }

    public void terminal(Finalized result) {
        int ttl = result.status() == ChatRunStatus.COMPLETED
                ? ChatSettings.DONE_TTL_SECONDS : ChatSettings.OTHER_TTL_SECONDS;
        append(result.runId(), "*", ttl, "terminal", "", result.status().code(),
                result.errorCode() == null ? "" : result.errorCode());
    }

    private void append(String id, String entryId, int ttl, String event, String text, String status, String error) {
        String result = redis.execute(APPEND, List.of(stream(id)), Integer.toString(ChatSettings.STREAM_ENTRIES),
                entryId, Integer.toString(ttl), event, text, status, error);
        if (result == null) {
            throw new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE);
        }
    }

    public StreamReader openStream(String id) {
        return new StreamReader(bytes(stream(id)), factory.getConnection());
    }

    /** A blocking XREAD connection belongs to one subscription and one reader thread. */
    public static final class StreamReader implements AutoCloseable {
        private final byte[] key;
        private final RedisConnection connection;

        private StreamReader(byte[] key, RedisConnection connection) {
            this.key = key;
            this.connection = connection;
        }

        public List<Event> read(String cursor) {
            var rows = ChatRedis.read(connection, StreamOffset.create(key, ReadOffset.from(cursor)));
            return rows == null ? List.of() : rows.stream().map(ChatRedis::event).toList();
        }

        @Override
        public void close() {
            connection.close();
        }
    }

    @SafeVarargs
    private static List<ByteRecord> read(RedisConnection connection, StreamOffset<byte[]>... offsets) {
        return connection.streamCommands().xRead(StreamReadOptions.empty().count(64)
                .block(Duration.ofMillis(ChatSettings.BLOCK_READ_MILLIS)), offsets);
    }

    private static Event event(ByteRecord record) {
        Map<String, String> decoded = new java.util.HashMap<>();
        record.getValue().forEach((key, value) -> decoded.put(new String(key, StandardCharsets.UTF_8),
                new String(value, StandardCharsets.UTF_8)));
        return new Event(record.getId().getValue(), decoded.get("type"), decoded.get("text"));
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private String stream(String run) {
        return prefix + "run:" + run;
    }

    private String account(String owner, String suffix) {
        return prefix + "account:{" + owner + "}:" + suffix;
    }

    private List<String> quotaKeys(String owner, Quota quota) {
        String slot = account(owner, quota.slot);
        return quota.rate == null ? List.of(slot) : List.of(slot, account(owner, quota.rate));
    }

    public record Event(String id, String type, String text) {}
}
