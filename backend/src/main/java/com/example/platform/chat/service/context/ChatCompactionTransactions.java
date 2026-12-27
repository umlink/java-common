package com.example.platform.chat.service.context;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.config.CompactionSettings;
import com.example.platform.chat.domain.ChatCompaction.Job;
import com.example.platform.chat.domain.ChatCompaction.Request;
import com.example.platform.chat.domain.ChatCompaction.Summary;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatInputs.Options;
import com.example.platform.chat.domain.ChatState.Usage;
import com.example.platform.chat.mapper.ChatMapper;
import com.example.platform.chat.mapper.CompactionMapper;
import com.example.platform.chat.service.model.ChatModels;
import java.util.concurrent.TimeUnit;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile(ChatSettings.PROFILE)
class ChatCompactionTransactions {
    private final ChatMapper chat;
    private final CompactionMapper jobs;
    private final ChatModels models;
    private final CompactionPlanner planner;
    private final ChatSettings settings;
    private final CompactionSettings config;

    ChatCompactionTransactions(ChatMapper chat, CompactionMapper jobs, ChatModels models, CompactionPlanner planner,
                               ChatSettings settings, CompactionSettings config) {
        this.chat = chat;
        this.jobs = jobs;
        this.models = models;
        this.planner = planner;
        this.settings = settings;
        this.config = config;
    }

    sealed interface Admission { String id(); }

    record Accepted(Job job, Summary old, CompactionPlanner.Plan plan, long deadline) implements Admission {
        @Override public String id() { return job.id(); }
    }

    enum Reason { REPLAY, AUTOMATIC_SKIP, MANUAL_SKIP }

    record NotScheduled(String id, Reason reason) implements Admission {}

    String existing(String owner, Request request) {
        if (chat.session(request.session(), owner) == null) throw new ChatFailure(ChatError.NOT_FOUND);
        return replay(request);
    }

    private String replay(Request request) {
        var prior = jobs.receipt(request);
        if (prior == null) return null;
        if (!prior.requestHash().equals(request.hash())) throw new ChatFailure(ChatError.KEY_CONFLICT);
        return prior.jobId();
    }

    // The session lock protects admission. Expiring old jobs must not lock other sessions' insert gaps.
    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 3)
    public Admission accept(String owner, String id, Request request, Options options, long deadline) {
        String session = request.session();
        var row = chat.lockSession(session, owner);
        if (row == null) throw new ChatFailure(ChatError.NOT_FOUND);
        String prior = replay(request);
        if (prior != null) return new NotScheduled(prior, Reason.REPLAY);
        jobs.expire(session);
        if (jobs.status(session, owner, null) != null) throw new ChatFailure(ChatError.SESSION_BUSY);
        Summary old = jobs.summary(session);
        var selected = authorize(session, options, old);
        var recent = chat.turnSizes(session, 0, row.nextMessageSeq(), settings.maxHistoryScan() + 1, false);
        var plan = planner.plan(session, old, recent, selected, request.automatic());
        var job = new Job(id, request, selected.selection(), old == null ? 0 : old.version(), plan.through());
        if (request.automatic() && (plan.skip() != null || jobs.attempted(job))) {
            return new NotScheduled(id, Reason.AUTOMATIC_SKIP);
        }
        long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
        jobs.insert(job, plan.skip(), Math.max(0, remaining));
        if (plan.skip() != null) return new NotScheduled(id, Reason.MANUAL_SKIP);
        return new Accepted(job, old, plan, deadline);
    }

    ChatModels.Resolved authorize(String session, Options options, Summary old) {
        var selected = models.select(session, options, null);
        if (old != null && !old.provider().equals(selected.selection().provider())) {
            models.checkProviderChange(options.allowProviderChange());
        }
        return selected;
    }

    @Transactional(timeout = 3)
    public void publish(String owner, Job job, String text, int saved, Usage usage) {
        if (chat.lockSession(job.request().session(), owner) == null || !config.enabled()) {
            jobs.finish(job.id(), "FAILED", "NOT_FOUND", null, usage);
            return;
        }
        if (jobs.finish(job.id(), "COMPLETED", null, saved, usage) == 0) return;
        int updated = job.baseVersion() == 0 ? jobs.createSummary(job, text) : jobs.advanceSummary(job, text);
        if (updated != 1) throw new IllegalStateException("Summary version changed");
    }
}
