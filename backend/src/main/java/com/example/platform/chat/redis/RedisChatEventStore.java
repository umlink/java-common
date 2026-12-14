package com.example.platform.chat.redis;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatEvents;
import com.example.platform.chat.domain.ChatEvents.Event;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Finalized;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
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
public class RedisChatEventStore {
    private static final DefaultRedisScript<String> APPEND = new DefaultRedisScript<>("""
            local id = redis.call('XADD', KEYS[1], 'MAXLEN', '=', ARGV[1], ARGV[2],
                                  'type', ARGV[4], 'text', ARGV[5], 'status', ARGV[6], 'error', ARGV[7])
            redis.call('EXPIRE', KEYS[1], ARGV[3])
            return id
            """, String.class);
    private final StringRedisTemplate redis;
    private final RedisConnectionFactory factory;
    private final String prefix;

    public RedisChatEventStore(StringRedisTemplate redis, RedisConnectionFactory factory, ChatSettings settings) {
        this.redis = redis;
        this.factory = factory;
        this.prefix = settings.redisNamespace() + ":chat:v13:";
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

    public ChatEvents.Reader openStream(String id) {
        return new StreamReader(bytes(stream(id)), factory.getConnection());
    }

    /** A blocking XREAD connection belongs to one subscription and one reader thread. */
    private static final class StreamReader implements ChatEvents.Reader {
        private final byte[] key;
        private final RedisConnection connection;

        private StreamReader(byte[] key, RedisConnection connection) {
            this.key = key;
            this.connection = connection;
        }

        @Override
        public List<Event> read(long after) {
            String cursor = after + "-0";
            var rows = RedisChatEventStore.read(connection, StreamOffset.create(key, ReadOffset.from(cursor)));
            return rows == null ? List.of() : rows.stream().map(RedisChatEventStore::event).toList();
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
        String type = decoded.get("type");
        if ("terminal".equals(type)) return new Event(0, type, null);
        String id = record.getId().getValue();
        // Only deltas use the application sequence as the Redis entry ID.
        long seq = id.endsWith("-0") ? Long.parseLong(id.substring(0, id.length() - 2)) : -1;
        return new Event(seq, type, decoded.get("text"));
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private String stream(String run) {
        return prefix + "run:" + run;
    }
}
