package com.example.platform.h5.stream;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatDeliveryMode;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatIdentity;
import com.example.platform.chat.domain.ChatState.StreamState;
import com.example.platform.chat.service.ChatSubscriptions;
import com.example.platform.chat.service.run.ChatRunService;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.CredentialsExpiredException;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Component
@Profile(ChatSettings.PROFILE)
public class ChatStream {
    private static final Logger LOG = LoggerFactory.getLogger(ChatStream.class);
    private static final String DELTA = "delta";
    private static final String TERMINAL = "terminal";
    private static final MediaType JSON = MediaType.APPLICATION_JSON;
    private final ChatRunService runs;
    private final ChatSubscriptions subscriptions;
    private final ChatSettings settings;
    private final Semaphore subscribers;
    private final ExecutorService streams = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("chat-stream-", 0).factory());

    public ChatStream(ChatRunService runs, ChatSubscriptions subscriptions, ChatSettings settings) {
        this.runs = runs;
        this.subscriptions = subscriptions;
        this.settings = settings;
        subscribers = new Semaphore(settings.subscribers());
    }

    @PreDestroy
    void shutdown() {
        streams.shutdownNow();
    }

    /** Null means 204; a confirmed terminal always wins over the delivery mode. */
    public SseEmitter subscribe(String owner, String run, Instant expiry, String lastEventId, BooleanSupplier responseCommitted) {
        long seq = cursor(lastEventId);
        StreamState status = runs.streamState(owner, run, 0);
        long now = System.nanoTime();
        long ttl = Math.min(Duration.between(Instant.now(), expiry).toMillis(), settings.streamTimeout().toMillis());
        if (ttl <= 0) {
            throw admissionTimeout(expiry);
        }
        if (status.status().terminal()) {
            var answer = new SseEmitter(Math.min(ttl, 3000L));
            try {
                answer.send(terminal(status));
                answer.complete();
            } catch (IOException ex) {
                answer.completeWithError(ex);
            }
            return answer;
        }
        if (status.deliveryMode() == ChatDeliveryMode.SNAPSHOT_ONLY) {
            return null;
        }
        long deadline = now + TimeUnit.MILLISECONDS.toNanos(ttl);
        String slot = ChatIdentity.id();
        subscriptions.reserveSubscription(owner, slot, ttl);
        long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
        if (remaining <= 0) {
            subscriptions.releaseSubscription(owner, slot);
            throw admissionTimeout(expiry);
        }
        var connection = new Connection(owner, run, slot, deadline, remaining, responseCommitted);
        if (!subscribers.tryAcquire()) {
            subscriptions.releaseSubscription(owner, slot);
            throw new ChatFailure(ChatError.SYSTEM_BUSY);
        }
        try {
            streams.execute(connection::write);
        } catch (RejectedExecutionException ex) {
            subscribers.release();
            subscriptions.releaseSubscription(owner, slot);
            throw new ChatFailure(ChatError.SYSTEM_BUSY);
        }
        try {
            streams.execute(() -> connection.read(seq));
        } catch (RejectedExecutionException ex) {
            connection.abort();
            connection.partDone();
            throw new ChatFailure(ChatError.SYSTEM_BUSY);
        }
        return connection.emitter;
    }

    private static RuntimeException admissionTimeout(Instant expiry) {
        return Duration.between(Instant.now(), expiry).toMillis() <= 0
                ? new CredentialsExpiredException("Chat access token expired")
                : new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE);
    }

    static long cursor(String value) {
        if (value == null || value.isEmpty()) {
            return 0;
        }
        if (!value.matches("0|[1-9][0-9]{0,18}")) {
            throw new ChatFailure(ChatError.INVALID_INPUT);
        }
        try {
            long seq = Long.parseLong(value);
            if (seq == Long.MAX_VALUE) {
                throw new ChatFailure(ChatError.INVALID_INPUT);
            }
            return seq;
        } catch (NumberFormatException ex) {
            throw new ChatFailure(ChatError.INVALID_INPUT);
        }
    }

    static SseEmitter.SseEventBuilder terminal(StreamState view) {
        return SseEmitter.event().name(TERMINAL)
                .data(new Terminal(view.runId(), view.status().code(), view.errorCode()), JSON);
    }

    public record Delta(String runId, long seq, String text) {}

    public record Terminal(String runId, String status, String errorCode) {}

    private record Frame(SseEmitter.SseEventBuilder event, int bytes) {}

    private final class Connection {
        final SseEmitter emitter;
        final String owner;
        final String run;
        final String slot;
        final long deadline;
        final BooleanSupplier responseCommitted;
        final AtomicInteger parts = new AtomicInteger(2);
        final ArrayDeque<Frame> queue = new ArrayDeque<>();
        // Object.wait ties up virtual thread carriers on Java 21.
        final ReentrantLock lock = new ReentrantLock();
        final Condition changed = lock.newCondition();
        volatile boolean aborted;
        boolean readDone;
        int queuedBytes;

        Connection(String owner, String run, String slot, long deadline, long remainingMillis,
                   BooleanSupplier responseCommitted) {
            this.owner = owner;
            this.run = run;
            this.slot = slot;
            this.responseCommitted = responseCommitted;
            this.deadline = deadline;
            emitter = new SseEmitter(remainingMillis);
            emitter.onCompletion(this::abort);
            emitter.onTimeout(this::abort);
            emitter.onError(ex -> abort());
        }

        void read(long initial) {
            long boundary = initial;
            long lastCheck = System.nanoTime();
            long lastHeartbeat = lastCheck;
            try (var reader = subscriptions.openStream(run)) {
                while (live()) {
                    var entries = reader.read(boundary);
                    if (!live()) {
                        break;
                    }
                    for (var e : entries) {
                        if (TERMINAL.equals(e.type())) {
                            settled();
                            return;
                        }
                        if (!DELTA.equals(e.type()) || e.seq() != boundary + 1 || e.text() == null) {
                            LOG.info("chat_stream_gap runId={} appliedSeq={}", run, boundary);
                            return;
                        }
                        long next = boundary + 1;
                        int weight = 256 + 6 * e.text().getBytes(StandardCharsets.UTF_8).length;
                        if (!offer(new Frame(SseEmitter.event().id(Long.toString(next)).name(DELTA)
                                .data(new Delta(run, next, e.text()), JSON), weight))) {
                            return;
                        }
                        boundary = next;
                    }
                    long now = System.nanoTime();
                    if (now - lastCheck >= TimeUnit.MILLISECONDS.toNanos(ChatSettings.BLOCK_READ_MILLIS)) {
                        if (settled()) {
                            break;
                        }
                        lastCheck = now;
                    }
                    if (now - lastHeartbeat >= TimeUnit.SECONDS.toNanos(ChatSettings.HEARTBEAT_SECONDS)) {
                        if (!offer(new Frame(SseEmitter.event().comment("heartbeat"), 32))) {
                            break;
                        }
                        lastHeartbeat = now;
                    }
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException ex) {
                LOG.info("chat_stream_read_closed runId={} error={}", run, ex.getClass().getSimpleName());
            } finally {
                closeQueue(false);
                partDone();
            }
        }

        boolean settled() throws InterruptedException {
            StreamState state = runs.streamState(owner, run, ChatSettings.BLOCK_READ_MILLIS);
            if (state.status().terminal()) {
                offer(new Frame(terminal(state), 256));
                return true;
            }
            return state.deliveryMode() == ChatDeliveryMode.SNAPSHOT_ONLY;
        }

        void write() {
            try {
                for (Frame frame; (frame = next()) != null; ) {
                    emitter.send(frame.event());
                    // MVC may buffer the first event before the handler is installed. Do not drain the
                    // bounded queue into that internal buffer while the response is still uncommitted.
                    while (live() && !responseCommitted.getAsBoolean()) {
                        Thread.sleep(10);
                    }
                }
                emitter.complete();
            } catch (IOException | RuntimeException ex) {
                emitter.completeWithError(ex);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                emitter.complete();
            } finally {
                abort();
                partDone();
            }
        }

        boolean live() {
            return !aborted && System.nanoTime() < deadline;
        }

        boolean offer(Frame frame) throws InterruptedException {
            long until = Math.min(deadline, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ChatSettings.BLOCK_READ_MILLIS));
            lock.lock();
            try {
                while (live() && (queue.size() >= ChatSettings.BUFFER_FRAMES || queuedBytes + frame.bytes() > ChatSettings.BUFFER_BYTES)) {
                    long remaining = until - System.nanoTime();
                    if (remaining <= 0) {
                        LOG.info("chat_stream_backpressure runId={}", run);
                        abort();
                        return false;
                    }
                    changed.awaitNanos(remaining);
                }
                if (!live()) return false;
                queue.addLast(frame);
                queuedBytes += frame.bytes();
                changed.signal();
                return true;
            } finally {
                lock.unlock();
            }
        }

        Frame next() throws InterruptedException {
            lock.lock();
            try {
                while (live() && !readDone && queue.isEmpty()) {
                    changed.awaitNanos(deadline - System.nanoTime());
                }
                if (!live() || queue.isEmpty()) return null;
                var frame = queue.removeFirst();
                queuedBytes -= frame.bytes();
                changed.signal();
                return frame;
            } finally {
                lock.unlock();
            }
        }

        void abort() {
            closeQueue(true);
        }

        void closeQueue(boolean discard) {
            lock.lock();
            try {
                readDone = true;
                if (discard) {
                    aborted = true;
                    queue.clear();
                    queuedBytes = 0;
                }
                changed.signalAll();
            } finally {
                lock.unlock();
            }
        }

        void partDone() {
            if (parts.decrementAndGet() == 0) {
                subscribers.release();
                subscriptions.releaseSubscription(owner, slot);
            }
        }
    }
}
