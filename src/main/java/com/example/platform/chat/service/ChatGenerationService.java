package com.example.platform.chat.service;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatDeliveryMode;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatIdentity;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Finalized;
import com.example.platform.chat.domain.ChatState.Lease;
import com.example.platform.chat.domain.ChatState.Snapshot;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

@Service
@Profile(ChatSettings.PROFILE)
public class ChatGenerationService {
    private static final Logger LOG = LoggerFactory.getLogger(ChatGenerationService.class);
    private static final Duration POLL = Duration.ofMillis(ChatSettings.BATCH_MILLIS);
    private static final long SAFE_MARGIN = Duration.ofMillis(250).toNanos();
    private final ChatRunTransactions tx;
    private final ChatContextService context;
    private final ChatRedis redis;
    private final ChatModels models;
    private final ChatModel model;
    private final OpenAiImageModel images;
    private final DeepSeekFiles documents;
    private final ChatFiles files;
    private final ChatSettings settings;
    private final ThreadPoolExecutor generators;
    private final ThreadPoolExecutor renewals;
    private final ScheduledExecutorService maintenance = Executors.newScheduledThreadPool(
            2, Thread.ofPlatform().daemon().name("chat-maintenance-", 0).factory());
    private final String instance = ChatIdentity.id();
    private final ConcurrentHashMap<String, Live> active = new ConcurrentHashMap<>();

    public ChatGenerationService(ChatRunTransactions tx, ChatContextService context, ChatRedis redis,
                                 ChatModel model, ChatSettings settings, ChatModels models,
                                 OpenAiImageModel images, ChatFiles files, DeepSeekFiles documents) {
        this.images = images;
        this.documents = documents;
        this.files = files;
        this.models = models;
        this.tx = tx;
        this.context = context;
        this.redis = redis;
        this.model = model;
        this.settings = settings;
        generators = pool(settings.generationSlots(), settings.pendingSlots(), "chat-generate-");
        renewals = pool(Math.min(4, settings.generationSlots()), settings.generationSlots(), "chat-renew-");
    }

    @PostConstruct
    void startMaintenance() {
        maintenance.scheduleWithFixedDelay(this::renewActive, 200, 200, TimeUnit.MILLISECONDS);
        long first = java.util.concurrent.ThreadLocalRandom.current().nextLong(5, 11);
        maintenance.scheduleWithFixedDelay(this::reap, first, first, TimeUnit.SECONDS);
    }

    @PreDestroy
    void shutdown() {
        active.values().forEach(live -> live.stop = true);
        maintenance.shutdownNow();
        renewals.shutdownNow();
        generators.shutdownNow();
    }

    public void enqueue(String runId, String owner, Instant tokenExpiry, Runnable release) {
        generators.execute(() -> {
            try { generate(runId, owner, tokenExpiry); }
            finally { release.run(); }
        });
    }

    public void stopLocal(String id) {
        Live live = active.get(id);
        if (live != null) {
            live.stop = true;
        }
    }

    void notifyTerminal(Finalized result) {
        if (result == null || !result.changed() || result.deliveryMode() != ChatDeliveryMode.STREAM) {
            return;
        }
        try {
            redis.terminal(result);
        } catch (DataAccessException | ChatFailure ex) {
            LOG.warn("chat_terminal_notification_failed runId={}", result.runId());
        }
    }

    private void generate(String id, String owner, Instant expiry) {
        Live live = new Live();
        try {
            long began = System.nanoTime();
            Lease lease = tx.claim(id, instance);
            if (lease == null) {
                return;
            }
            live.confirm(began, lease);
            active.put(id, live);
            var run = tx.run(id);
            if (run == null || !valid(live)) {
                return;
            }
            var selected = models.forRun(id);
            if (run.outputType() != selected.selection().outputType()) throw new ChatFailure(ChatError.MODEL_CHANGED);
            long deadline = began + Duration.between(lease.now(), lease.deadlineAt()).toNanos();
            Runnable beforeSend = () -> checkProviderCall(id, expiry, live, selected);
            if (run.outputType() == ChatOutputType.IMAGE) {
                String prompt = tx.prompt(run.userMessageId());
                beforeSend.run();
                generateImage(id, owner, selected, prompt, deadline, live);
                return;
            }
            try (var uploads = documents.new Batch(selected.target(), deadline, beforeSend, live::check)) {
                var input = context.build(run, owner, selected, live::check, uploads);
                beforeSend.run();
                try (ChatModel.Call call = model.open(id, input, selected)) {
                    consume(new Output(id, live), call);
                }
            }
        } catch (Stopped ignored) {
            // Ownership was lost or the task has already reached a committed terminal state.
        } catch (ChatFailure ex) {
            if (active.containsKey(id)) {
                finish(id, ChatRunStatus.INTERRUPTED, ex.error(), null, null, null);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            // The bounded lease and the indexed sweeper cover a terminated worker.
        } catch (DataAccessException | TransactionException ex) {
            // A claim with unknown commit never starts an upstream call.
            LOG.warn("chat_db_write_unconfirmed runId={}", id);
        } catch (RuntimeException ex) {
            LOG.warn("chat_generation_failed runId={} error={}", id, ex.getClass().getSimpleName());
            if (active.containsKey(id)) {
                finish(id, ChatRunStatus.INTERRUPTED, ChatError.UNKNOWN_FINISH, null, null, null);
            }
        } finally {
            active.remove(id);
            redis.releaseRun(owner, id, false);
        }
    }

    private void checkProviderCall(String id, Instant expiry, Live live, ChatModels.Resolved selected) {
        var selection = selected.selection();
        if (!"default".equals(selection.modelId())) {
            models.resolve(selection.modelId(), selection.modelVersion(), selection.effort());
        }
        if (!valid(live) || !eligible(id, expiry) || !valid(live) || !expiry.isAfter(Instant.now())) {
            throw new ChatFailure(ChatError.GENERATION_PAUSED);
        }
    }

    private void generateImage(String id, String owner, ChatModels.Resolved selected, String prompt,
                               long deadline, Live live) throws InterruptedException {
        var result = images.generate(id, selected.target(), prompt, deadline, live::check);
        live.check();
        if (result.error() != null) {
            boolean failed = result.error() == ChatError.MODEL_ERROR || result.error() == ChatError.MODEL_REFUSED;
            finish(id, failed ? ChatRunStatus.FAILED : ChatRunStatus.INTERRUPTED,
                    result.error(), null, null, result.requestId());
            return;
        }
        String imageId;
        try {
            imageId = files.stageGenerated(owner, result.bytes(), live::check);
        } catch (ChatFailure failure) {
            boolean invalid = failure.error() == ChatError.UNSUPPORTED_FILE;
            finish(id, invalid ? ChatRunStatus.FAILED : ChatRunStatus.INTERRUPTED,
                    invalid ? ChatError.MODEL_ERROR : failure.error(), null, null, result.requestId());
            return;
        }
        live.check();
        finish(id, ChatRunStatus.COMPLETED, null, null, null, result.requestId(), imageId);
    }

    private boolean eligible(String id, Instant expiry) {
        var run = tx.run(id);
        if (run == null || run.status() != ChatRunStatus.RUNNING || !instance.equals(run.ownerInstanceId())
                || !expiry.isAfter(Instant.now())) {
            return false;
        }
        try {
            return redis.mayStart();
        } catch (DataAccessException ex) {
            return false;
        }
    }

    private void consume(Output output, ChatModel.Call call) throws InterruptedException {
        long lastEvent = System.nanoTime();
        while (valid(output.live)) {
            ChatModel.Event event = call.next(POLL);
            output.live.check();
            if (event == ChatModel.Activity.REASONING) {
                lastEvent = System.nanoTime();
            } else if (event instanceof ChatModel.Delta delta) {
                lastEvent = System.nanoTime();
                if (!output.append(delta.text())) {
                    output.flush();
                    finish(output.id, ChatRunStatus.INTERRUPTED, ChatError.OUTPUT_LIMIT, output.snapshot(), null, null);
                    return;
                }
            } else if (event instanceof ChatModel.End end) {
                boolean preserve = end.status() == ChatRunStatus.COMPLETED || end.error() == ChatError.OUTPUT_LIMIT;
                if (preserve) {
                    output.flush();
                }
                Snapshot snapshot = preserve ? output.snapshot() : null;
                if (end.status() == ChatRunStatus.COMPLETED && snapshot.text().isBlank()) {
                    finish(output.id, ChatRunStatus.FAILED, ChatError.MODEL_ERROR, null, end.usage(), end.providerId());
                } else {
                    finish(output.id, end.status(), end.error(), snapshot, end.usage(), end.providerId());
                }
                return;
            }
            long now = System.nanoTime();
            output.periodic(now);
            if (now - lastEvent >= settings.modelIdle().toNanos()) {
                finish(output.id, ChatRunStatus.INTERRUPTED, ChatError.MODEL_TIMEOUT, null, null, null);
                return;
            }
        }
    }

    private void finish(String id, ChatRunStatus status, ChatError error, Snapshot snapshot,
                        Integer usage, String providerId) {
        finish(id, status, error, snapshot, usage, providerId, null);
    }

    private void finish(String id, ChatRunStatus status, ChatError error, Snapshot snapshot,
                        Integer usage, String providerId, String imageId) {
        try {
            notifyTerminal(tx.finish(id, instance, status, error, snapshot, usage, providerId, imageId));
        } catch (DataAccessException | TransactionException ex) {
            // Resolve ambiguous commits from a fresh primary read; never switch a committed terminal to FAILED.
            try {
                var view = tx.view(id, null);
                if (!view.status().terminal()) {
                    notifyTerminal(tx.finish(id, instance, status, error, snapshot, usage, providerId, imageId));
                }
            } catch (DataAccessException | TransactionException retry) {
                LOG.warn("chat_terminal_unconfirmed runId={}", id);
            }
        }
    }

    private void renewActive() {
        long now = System.nanoTime();
        active.forEach((id, live) -> {
            if (valid(live) && now >= live.nextRenew && live.renewing.compareAndSet(false, true)) {
                try {
                    renewals.execute(() -> renew(id, live));
                } catch (java.util.concurrent.RejectedExecutionException ex) {
                    live.renewing.set(false);
                }
            }
        });
    }

    private void renew(String id, Live live) {
        long sent = System.nanoTime();
        try {
            if (valid(live)) {
                Lease lease = tx.renew(id, instance);
                if (lease == null) {
                    live.stop = true;
                } else {
                    live.confirm(sent, lease);
                }
            }
        } catch (DataAccessException | TransactionException ex) {
            live.nextRenew = sent + Duration.ofSeconds(1).toNanos();
            LOG.warn("chat_lease_unconfirmed runId={}", id);
        } finally {
            live.renewing.set(false);
        }
    }

    private void reap() {
        try {
            tx.expiredPending().forEach(this::reapOne);
            tx.expiredRunning().forEach(this::reapOne);
        } catch (RuntimeException ex) {
            LOG.warn("chat_reaper_delayed error={}", ex.getClass().getSimpleName());
        }
    }

    private void reapOne(String id) {
        try {
            notifyTerminal(tx.reap(id));
        } catch (RuntimeException ex) {
            LOG.warn("chat_reap_deferred runId={}", id);
        }
    }

    private static boolean valid(Live live) {
        return !live.stop && System.nanoTime() < live.validUntil;
    }

    private static ThreadPoolExecutor pool(int workers, int queue, String name) {
        return new ThreadPoolExecutor(workers, workers, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(queue),
                Thread.ofPlatform().daemon().name(name, 0).factory(), new ThreadPoolExecutor.AbortPolicy());
    }

    private static final class Live {
        final AtomicBoolean renewing = new AtomicBoolean();
        volatile boolean stop;
        volatile long validUntil;
        volatile long nextRenew;

        void check() {
            if (!valid(this)) {
                throw new Stopped();
            }
        }

        void confirm(long sent, Lease lease) {
            validUntil = sent + ChatRunTransactions.remaining(lease).toNanos() - SAFE_MARGIN;
            nextRenew = sent + Duration.ofSeconds(ChatSettings.RENEW_SECONDS).toNanos();
        }
    }

    private final class Output {
        private final String id;
        private final Live live;
        private final StringBuilder body = new StringBuilder();
        private final StringBuilder pending = new StringBuilder();
        private long seq;
        private long savedSeq;
        private long lastFlush = System.nanoTime();
        private long lastSave = lastFlush;
        private int bytes;
        private int pendingBytes;
        private ChatDeliveryMode mode = ChatDeliveryMode.STREAM;

        Output(String id, Live live) {
            this.id = id;
            this.live = live;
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
            live.check();
            String batch = pending.toString();
            pending.setLength(0);
            pendingBytes = 0;
            body.append(batch);
            seq++;
            lastFlush = System.nanoTime();
            if (mode == ChatDeliveryMode.STREAM) {
                try {
                    redis.delta(id, seq, batch);
                } catch (DataAccessException | ChatFailure ex) {
                    save(ChatDeliveryMode.SNAPSHOT_ONLY);
                    mode = ChatDeliveryMode.SNAPSHOT_ONLY;
                    LOG.warn("chat_delivery_snapshot_only runId={} deltaSeq={}", id, seq);
                }
            }
        }

        Snapshot snapshot() {
            return new Snapshot(seq, body.toString());
        }

        private void save(ChatDeliveryMode target) {
            live.check();
            Snapshot version = snapshot();
            try {
                if (!tx.snapshot(id, instance, version, target)) {
                    throw new Stopped();
                }
            } catch (DataAccessException | TransactionException ex) {
                var current = tx.view(id, null);
                if (current.status().terminal()) {
                    throw new Stopped();
                }
                if (current.snapshotSeq() == version.seq() && !current.text().equals(version.text())) {
                    throw new IllegalStateException("Snapshot reconciliation did not match the saved text");
                }
                if (current.snapshotSeq() < version.seq() || current.deliveryMode() != target) {
                    live.check();
                    if (!tx.snapshot(id, instance, version, target)) {
                        throw new Stopped();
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

    private static final class Stopped extends RuntimeException {}
}
