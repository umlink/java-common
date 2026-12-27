package com.example.platform.chat.service.run;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatDeliveryMode;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatIdentity;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Finalized;
import com.example.platform.chat.domain.ChatState.Lease;
import com.example.platform.chat.provider.ChatModel;
import com.example.platform.chat.redis.RedisChatEventStore;
import com.example.platform.chat.redis.RedisChatQuota;
import com.example.platform.chat.service.context.ChatCompactionService;
import com.example.platform.chat.service.context.ChatContextService;
import com.example.platform.chat.service.model.ChatModels;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.core.task.support.ContextPropagatingTaskDecorator;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

@Service
@Profile(ChatSettings.PROFILE)
public class ChatGenerationService {
    private static final Logger LOG = LoggerFactory.getLogger(ChatGenerationService.class);
    private static final long SAFE_MARGIN = Duration.ofMillis(250).toNanos();
    private final ChatRunTransactions tx;
    private final ChatContextService context;
    private final RedisChatQuota quota;
    private final RedisChatEventStore events;
    private final ChatModels models;
    private final ChatModel model;
    private final ChatCompactionService compaction;
    private final ChatImageGeneration images;
    private final ChatTextOutput text;
    private final MeterRegistry metrics;
    private final ContextPropagatingTaskDecorator traces = new ContextPropagatingTaskDecorator();
    private final ThreadPoolExecutor generators;
    private final Semaphore attachments;
    private final ThreadPoolExecutor renewals;
    private final ScheduledExecutorService maintenance = Executors.newScheduledThreadPool(
            2, Thread.ofPlatform().daemon().name("chat-maintenance-", 0).factory());
    private final String instance = ChatIdentity.id();
    private final ConcurrentHashMap<String, Live> active = new ConcurrentHashMap<>();

    public ChatGenerationService(ChatRunTransactions tx, ChatContextService context, RedisChatQuota quota,
                                 ChatModel model, ChatSettings settings, ChatModels models,
                                 ChatImageGeneration images, ChatTextOutput text, MeterRegistry metrics,
                                 ChatCompactionService compaction, RedisChatEventStore events) {
        this.events = events;
        this.compaction = compaction;
        this.metrics = metrics;
        this.images = images;
        this.text = text;
        this.models = models;
        this.tx = tx;
        this.context = context;
        this.quota = quota;
        this.model = model;
        attachments = new Semaphore(settings.attachmentSlots());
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

    boolean queueFull() {
        return generators.getQueue().remainingCapacity() == 0;
    }

    private record Queued(String id, Runnable work, Runnable release) implements Runnable {
        @Override
        public void run() {
            try {
                work.run();
            } finally {
                release.run();
            }
        }
    }

    public void enqueue(String runId, String owner, Instant tokenExpiry, Runnable release) {
        long queued = System.nanoTime();
        generators.execute(new Queued(runId, traces.decorate(() -> {
            metrics.timer("chat.queue.wait").record(System.nanoTime() - queued, TimeUnit.NANOSECONDS);
            generate(runId, owner, tokenExpiry);
        }), release));
    }

    private void removeQueued(String id) {
        for (var task : generators.getQueue()) {
            if (task instanceof Queued queued && queued.id().equals(id) && generators.remove(task)) {
                queued.release().run();
                return;
            }
        }
    }

    public void stopLocal(String id) {
        Live live = active.get(id);
        if (live != null) {
            live.stop = true;
        }
    }

    void notifyTerminal(Finalized result) {
        if (result == null || !result.changed()) return;
        // A queued task can no longer be claimed. Rejection releases directly in the submitter.
        if (result.queuedOwner() != null && !ChatError.EXECUTOR_REJECTED.code().equals(result.errorCode())) {
            removeQueued(result.runId());
            quota.releaseRun(result.queuedOwner(), result.runId(), false);
        }
        metrics.counter("chat.run.terminal", "status", result.status().code(),
                "reason", result.errorCode() == null ? "none" : result.errorCode()).increment();
        if (result.deliveryMode() != ChatDeliveryMode.STREAM) return;
        try {
            events.terminal(result);
        } catch (DataAccessException | ChatFailure ex) {
            LOG.warn("chat_terminal_notification_failed runId={}", result.runId());
        }
    }

    private void generate(String id, String owner, Instant expiry) {
        Live live = new Live();
        Runnable afterAnswer = null;
        long began = System.nanoTime();
        try {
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
            Runnable beforeSend = () -> checkProviderCall(owner, id, expiry, live, selected);
            if (run.outputType() == ChatOutputType.IMAGE) {
                String prompt = tx.prompt(run.userMessageId());
                beforeSend.run();
                finish(id, images.generate(id, owner, selected, prompt, deadline, live::check));
                return;
            }
            String prefix = run.continuedFrom() == null ? "" : tx.prompt(run.assistantMessageId());
            var input = context.build(run, owner, selected, prefix);
            // Document uploads and encoded images can remain in memory throughout the call.
            boolean withFiles = !input.attachments().isEmpty();
            if (withFiles && !attachments.tryAcquire()) throw new ChatFailure(ChatError.SYSTEM_BUSY);
            ChatTextOutput.Result output = null;
            try (ChatModel.Call call = model.open(id, input, selected, deadline, beforeSend, live::check)) {
                output = text.read(id, instance, prefix, call, began, live::check);
            } catch (RuntimeException ex) {
                // Once read returned, only close can fail. Preserve the result across cleanup failures.
                if (output == null) throw ex;
                LOG.warn("chat_model_close_failed runId={} error={}", id, ex.getClass().getSimpleName());
            } finally {
                if (withFiles) attachments.release();
            }
            var end = output.end();
            var result = finish(id, RunOutcome.text(end.status(), end.error(), output.snapshot(),
                    end.usage(), end.providerId(), end.status() == ChatRunStatus.COMPLETED
                            ? ChatContextService.historyTokens(input, end, output.generatedBytes()) : null));
            if (result != null && result.changed() && result.status() == ChatRunStatus.COMPLETED
                    && output.generatedBytes() >= input.checkAfterBytes()) {
                var selection = selected.selection();
                afterAnswer = () -> compaction.afterAnswer(owner, expiry, run.sessionId(), id,
                        selection.modelId(), selection.modelVersion());
            }
        } catch (CancellationException ignored) {
            // Ownership was lost or the task has already reached a committed terminal state.
        } catch (ChatFailure ex) {
            if (active.containsKey(id)) {
                finish(id, RunOutcome.interrupted(ex.error()));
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
                finish(id, RunOutcome.interrupted(ChatError.UNKNOWN_FINISH));
            }
        } finally {
            if (active.remove(id) != null) {
                metrics.timer("chat.generation").record(System.nanoTime() - began, TimeUnit.NANOSECONDS);
            }
            quota.releaseRun(owner, id, false);
        }
        if (afterAnswer != null) afterAnswer.run();
    }

    private void checkProviderCall(String owner, String id, Instant expiry, Live live, ChatModels.Resolved selected) {
        var selection = selected.selection();
        if (!"default".equals(selection.modelId())) {
            models.resolve(selection.modelId(), selection.modelVersion(), selection.effort());
        }
        if (!valid(live) || !expiry.isAfter(Instant.now()) || !quota.mayStartRun(owner, id)) {
            throw new ChatFailure(ChatError.GENERATION_PAUSED);
        }
        // Another instance may have cancelled the run while we waited for Redis admission.
        var run = tx.run(id);
        if (run == null || run.status() != ChatRunStatus.RUNNING || !instance.equals(run.ownerInstanceId())
                || !valid(live) || !expiry.isAfter(Instant.now())) {
            throw new ChatFailure(ChatError.GENERATION_PAUSED);
        }
    }

    private Finalized finish(String id, RunOutcome outcome) {
        Finalized result;
        try {
            result = tx.finish(id, instance, outcome);
        } catch (DataAccessException | TransactionException ex) {
            // Resolve ambiguous commits from a fresh primary read; never switch a committed terminal to FAILED.
            try {
                if (tx.view(id, null).status().terminal()) return null;
                result = tx.finish(id, instance, outcome);
            } catch (DataAccessException | TransactionException retry) {
                LOG.warn("chat_terminal_unconfirmed runId={}", id);
                return null;
            }
        }
        notifyTerminal(result);
        return result;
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
                throw new CancellationException();
            }
        }

        void confirm(long sent, Lease lease) {
            validUntil = sent + ChatRunTransactions.remaining(lease).toNanos() - SAFE_MARGIN;
            nextRenew = sent + Duration.ofSeconds(ChatSettings.RENEW_SECONDS).toNanos();
        }
    }
}
