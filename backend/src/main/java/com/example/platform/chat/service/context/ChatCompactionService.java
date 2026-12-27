package com.example.platform.chat.service.context;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.config.CompactionSettings;
import com.example.platform.chat.domain.ChatCompaction.Request;
import com.example.platform.chat.domain.ChatCompaction.Status;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatIdentity;
import com.example.platform.chat.domain.ChatInputs;
import com.example.platform.chat.domain.ChatInputs.Options;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.mapper.CompactionMapper;
import com.example.platform.chat.provider.ChatModel;
import com.example.platform.chat.redis.RedisChatQuota;
import com.example.platform.chat.service.context.ChatCompactionTransactions.Accepted;
import com.example.platform.chat.service.context.ChatCompactionTransactions.Admission;
import com.example.platform.chat.service.context.ChatCompactionTransactions.NotScheduled;
import com.example.platform.chat.service.context.ChatCompactionTransactions.Reason;
import com.example.platform.chat.service.model.PromptBudget;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.core.task.support.ContextPropagatingTaskDecorator;
import org.springframework.stereotype.Service;

@Service
@Profile(ChatSettings.PROFILE)
public class ChatCompactionService {
    private static final Logger LOG = LoggerFactory.getLogger(ChatCompactionService.class);
    private final CompactionSettings config;
    private final ChatCompactionTransactions tx;
    private final CompactionMapper jobs;
    private final RedisChatQuota quota;
    private final ChatModel model;
    private final CompactionPlanner planner;
    private final ContextPropagatingTaskDecorator traces = new ContextPropagatingTaskDecorator();
    // One worker, one waiting request. Reserve capacity before creating a paid job.
    private final Semaphore slots = new Semaphore(2);
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(2), Thread.ofPlatform().daemon().name("chat-summary-", 0).factory());

    public ChatCompactionService(CompactionSettings config, ChatCompactionTransactions tx, CompactionMapper jobs,
                                 RedisChatQuota quota, ChatModel model, CompactionPlanner planner) {
        this.config = config;
        this.tx = tx;
        this.jobs = jobs;
        this.quota = quota;
        this.model = model;
        this.planner = planner;
    }

    @PreDestroy
    void shutdown() { worker.shutdownNow(); }

    public Status status(String owner, String session, String id) {
        var status = jobs.status(session, owner, id);
        if (status == null) throw new ChatFailure(ChatError.NOT_FOUND);
        return status;
    }

    public String compact(String owner, Instant expiry, String session, String key, String modelId,
                          String version, boolean confirmed) {
        ChatInputs.validateKey(key);
        if (modelId == null || version == null) throw new ChatFailure(ChatError.INVALID_INPUT);
        var options = new Options(modelId, version, null, List.of(), confirmed);
        var request = new Request(session, false, key, options.digest(session, "", null));
        String prior = tx.existing(owner, request);
        if (prior != null) return prior;
        if (!config.enabled()) throw new ChatFailure(ChatError.NOT_FOUND);
        if (!slots.tryAcquire()) throw new ChatFailure(ChatError.SYSTEM_BUSY);
        boolean queued = false;
        try {
            var admission = accept(owner, request, options);
            if (!(admission instanceof Accepted accepted)) return admission.id();
            try {
                worker.execute(traces.decorate(() -> run(owner, expiry, accepted, options)));
                queued = true;
            } catch (RejectedExecutionException rejected) {
                quota.releaseCompaction(owner, accepted.id(), true);
                jobs.finish(accepted.id(), "FAILED", ChatError.EXECUTOR_REJECTED.code(), null, null);
            }
            return accepted.id();
        } finally {
            if (!queued) slots.release();
        }
    }

    public void afterAnswer(String owner, Instant expiry, String session, String run, String modelId, String version) {
        if (!config.enabled() || !config.automatic() || !slots.tryAcquire()) return;
        try {
            worker.execute(traces.decorate(() -> {
                try {
                    var options = new Options(modelId, version, null, List.of(), false);
                    var request = new Request(session, true, run, options.digest(session, "", null));
                    if (accept(owner, request, options) instanceof Accepted accepted) {
                        execute(owner, expiry, accepted, options);
                    }
                } catch (ChatFailure skipped) {
                    LOG.debug("chat_auto_summary_skipped reason={}", skipped.error().code());
                } catch (RuntimeException failure) {
                    LOG.warn("chat_auto_summary_unavailable error={}", failure.getClass().getSimpleName());
                } finally {
                    slots.release();
                }
            }));
        } catch (RejectedExecutionException rejected) {
            slots.release();
        }
    }

    private Admission accept(String owner, Request request, Options options) {
        String id = ChatIdentity.id();
        // Waiting for the session lock must consume the same budget as the account reservation.
        long ttl = config.timeout().toMillis();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ttl);
        quota.reserveCompaction(owner, id, ttl);
        Admission admission;
        try {
            admission = tx.accept(owner, id, request, options, deadline);
        } catch (RuntimeException | Error failure) {
            quota.releaseCompaction(owner, id, true);
            throw failure;
        }
        if (admission instanceof NotScheduled skipped) {
            quota.releaseCompaction(owner, id, skipped.reason() != Reason.MANUAL_SKIP);
        }
        return admission;
    }

    private void run(String owner, Instant expiry, Accepted accepted, Options options) {
        try {
            execute(owner, expiry, accepted, options);
        } finally {
            slots.release();
        }
    }

    private void execute(String owner, Instant expiry, Accepted accepted, Options options) {
        String id = accepted.id();
        try {
            if (jobs.claim(id) != 1) return;
            String session = accepted.job().request().session();
            var messages = planner.messages(session, accepted.old(), accepted.plan());
            var selected = tx.authorize(session, options, accepted.old());
            if (!config.enabled() || !quota.mayStartCompaction(owner, id)
                    || !jobs.valid(id, owner) || !expiry.isAfter(Instant.now())) {
                throw new ChatFailure(ChatError.GENERATION_PAUSED);
            }
            var timeout = Duration.ofNanos(accepted.deadline() - System.nanoTime());
            if (timeout.toMillis() < 1) throw new ChatFailure(ChatError.MODEL_TIMEOUT);
            try (var call = model.summarize(id, messages, selected, timeout, accepted.plan().maxTokens())) {
                readResult(call, owner, accepted);
            }
        } catch (ChatFailure failure) {
            jobs.finish(id, "FAILED", failure.error().code(), null, null);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            jobs.finish(id, "FAILED", ChatError.UNKNOWN_FINISH.code(), null, null);
        } catch (RuntimeException failure) {
            LOG.warn("chat_summary_failed jobId={} error={}", id, failure.getClass().getSimpleName());
            jobs.finish(id, "FAILED", ChatError.UNKNOWN_FINISH.code(), null, null);
        } finally {
            quota.releaseCompaction(owner, id, false);
        }
    }

    private void readResult(ChatModel.Call call, String owner, Accepted accepted) throws InterruptedException {
        long until = accepted.deadline();
        StringBuilder text = new StringBuilder();
        int size = CompactionPlanner.summaryCost("");
        var plan = accepted.plan();
        var job = accepted.job();
        long remaining;
        while ((remaining = until - System.nanoTime()) > 0) {
            var event = call.next(Duration.ofNanos(remaining));
            if (event == null) break;
            if (event instanceof ChatModel.Delta delta) {
                // Discard oversized output but keep reading for final usage within the original deadline.
                if (size > plan.maxCost()) continue;
                size += PromptBudget.bytes(delta.text());
                if (size <= plan.maxCost()) text.append(delta.text());
            } else if (event instanceof ChatModel.End end) {
                if (size > plan.maxCost()) {
                    jobs.finish(job.id(), "SKIPPED", "NO_SAVINGS", null, end.usage());
                } else if (end.status() != ChatRunStatus.COMPLETED || text.toString().isBlank()) {
                    var reason = end.error() == null ? ChatError.MODEL_ERROR : end.error();
                    jobs.finish(job.id(), "FAILED", reason.code(), null, end.usage());
                } else {
                    tx.publish(owner, job, text.toString(), plan.replaced() - size, end.usage());
                }
                return;
            }
        }
        throw new ChatFailure(ChatError.MODEL_TIMEOUT);
    }
}
