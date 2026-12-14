package com.example.platform.chat.service.run;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatDeliveryMode;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Snapshot;
import com.example.platform.chat.provider.ChatModel;
import com.example.platform.chat.redis.RedisChatEventStore;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

@Component
@Profile(ChatSettings.PROFILE)
final class ChatTextOutput {
    private static final Logger LOG = LoggerFactory.getLogger(ChatTextOutput.class);
    private static final Duration POLL = Duration.ofMillis(ChatSettings.BATCH_MILLIS);
    private final ChatRunTransactions tx;
    private final RedisChatEventStore events;
    private final ChatSettings settings;
    private final MeterRegistry metrics;

    ChatTextOutput(ChatRunTransactions tx, RedisChatEventStore events, ChatSettings settings, MeterRegistry metrics) {
        this.tx = tx;
        this.events = events;
        this.settings = settings;
        this.metrics = metrics;
    }

    record Result(ChatModel.End end, Snapshot snapshot, int generatedBytes) {}

    Result read(String id, String instance, String prefix, ChatModel.Call call, long began, Runnable checkActive)
            throws InterruptedException {
        var output = new Output(id, instance, prefix, checkActive);
        long lastEvent = System.nanoTime();
        while (true) {
            checkActive.run();
            ChatModel.Event event = call.next(POLL);
            checkActive.run();
            if (event == ChatModel.Activity.REASONING) {
                lastEvent = System.nanoTime();
            } else if (event instanceof ChatModel.Delta delta) {
                lastEvent = System.nanoTime();
                if (output.seq == 0) {
                    metrics.timer("chat.generation.first.text").record(lastEvent - began, TimeUnit.NANOSECONDS);
                }
                if (!output.append(delta.text())) {
                    output.flush();
                    var limit = new ChatModel.End(ChatRunStatus.INTERRUPTED, ChatError.OUTPUT_LIMIT, null, null);
                    return new Result(limit, output.snapshot(), output.bytes);
                }
            } else if (event instanceof ChatModel.End end) {
                if (end.status() == ChatRunStatus.COMPLETED && !output.hasContent) {
                    end = new ChatModel.End(ChatRunStatus.FAILED, ChatError.MODEL_ERROR, end.usage(), end.providerId());
                }
                boolean flushTail = end.status() == ChatRunStatus.COMPLETED || end.error() == ChatError.OUTPUT_LIMIT;
                if (flushTail) output.flush();
                boolean interrupted = end.error() == ChatError.STREAM_BROKEN || end.error() == ChatError.MODEL_TIMEOUT;
                return new Result(end, flushTail || interrupted ? output.snapshot() : null, output.bytes);
            }
            long now = System.nanoTime();
            output.periodic(now);
            if (now - lastEvent >= settings.modelIdle().toNanos()) {
                var timeout = new ChatModel.End(ChatRunStatus.INTERRUPTED, ChatError.MODEL_TIMEOUT, null, null);
                return new Result(timeout, output.snapshot(), output.bytes);
            }
        }
    }

    private final class Output {
        private final String id;
        private final String instance;
        private final Runnable checkActive;
        private final StringBuilder body = new StringBuilder();
        private final StringBuilder pending = new StringBuilder();
        private long seq;
        private long savedSeq;
        private long lastFlush = System.nanoTime();
        private long lastSave = lastFlush;
        private int bytes;
        private int pendingBytes;
        private ChatDeliveryMode mode = ChatDeliveryMode.STREAM;

        private boolean hasContent;

        Output(String id, String instance, String prefix, Runnable checkActive) {
            // Sequence zero already contains the prior reply. Stream and meter only new text.
            body.append(prefix);
            this.id = id;
            this.instance = instance;
            this.checkActive = checkActive;
        }

        boolean append(String text) {
            for (int i = 0; i < text.length(); ) {
                int point = text.codePointAt(i);
                int size = width(point);
                if (bytes + size > settings.maxOutputBytes()) {
                    return false;
                }
                if (pendingBytes + size > ChatSettings.BATCH_BYTES) {
                    flush();
                }
                if (!Character.isWhitespace(point)) hasContent = true;
                pending.appendCodePoint(point);
                pendingBytes += size;
                bytes += size;
                i += Character.charCount(point);
            }
            if (seq == 0 || pendingBytes >= ChatSettings.BATCH_BYTES) {
                flush();
            }
            return true;
        }

        void periodic(long now) {
            if (!pending.isEmpty() && now - lastFlush >= POLL.toNanos()) {
                flush();
            }
            if (seq != savedSeq && now - lastSave >= Duration.ofMillis(ChatSettings.SNAPSHOT_MILLIS).toNanos()) {
                save(mode);
            }
        }

        void flush() {
            if (pending.isEmpty()) {
                return;
            }
            checkActive.run();
            String batch = pending.toString();
            pending.setLength(0);
            pendingBytes = 0;
            body.append(batch);
            seq++;
            lastFlush = System.nanoTime();
            if (mode == ChatDeliveryMode.STREAM) {
                try {
                    events.delta(id, seq, batch);
                } catch (DataAccessException | ChatFailure ex) {
                    save(ChatDeliveryMode.SNAPSHOT_ONLY);
                    mode = ChatDeliveryMode.SNAPSHOT_ONLY;
                    metrics.counter("chat.delivery.degraded").increment();
                    LOG.warn("chat_delivery_snapshot_only runId={} deltaSeq={}", id, seq);
                }
            }
        }

        Snapshot snapshot() {
            return new Snapshot(seq, body.toString());
        }

        private void save(ChatDeliveryMode target) {
            checkActive.run();
            Snapshot version = snapshot();
            try {
                if (!tx.snapshot(id, instance, version, target)) {
                    throw new CancellationException();
                }
            } catch (DataAccessException | TransactionException ex) {
                var current = tx.view(id, null);
                if (current.status().terminal()) {
                    throw new CancellationException();
                }
                if (current.snapshotSeq() == version.seq() && !current.text().equals(version.text())) {
                    throw new IllegalStateException("Snapshot reconciliation did not match the saved text");
                }
                if (current.snapshotSeq() < version.seq() || current.deliveryMode() != target) {
                    checkActive.run();
                    if (!tx.snapshot(id, instance, version, target)) {
                        throw new CancellationException();
                    }
                }
            }
            savedSeq = version.seq();
            lastSave = System.nanoTime();
        }
    }

    private static int width(int point) {
        if (point <= 0x7f) {
            return 1;
        }
        if (point <= 0x7ff) {
            return 2;
        }
        return point <= 0xffff ? 3 : 4;
    }
}
