package com.example.platform.chat.service.context;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.config.CompactionSettings;
import com.example.platform.chat.domain.ChatCompaction.Status;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatState.TurnSize;
import com.example.platform.chat.domain.ChatState.Usage;
import com.example.platform.chat.mapper.ChatMapper;
import com.example.platform.chat.mapper.CompactionMapper;
import com.example.platform.chat.service.model.ChatModels;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** A preview of saved history for the selected model. Drafts never leave the browser here. */
@Service
@Profile(ChatSettings.PROFILE)
public class ChatContextUsage {
    private final ChatMapper mapper;
    private final ChatModels models;
    private final ChatSettings settings;

    private final CompactionMapper jobs;
    private final CompactionSettings config;
    private final CompactionPlanner planner;

    public ChatContextUsage(ChatMapper mapper, ChatModels models, ChatSettings settings, CompactionMapper jobs,
                            CompactionSettings config, CompactionPlanner planner) {
        this.jobs = jobs;
        this.config = config;
        this.planner = planner;
        this.mapper = mapper;
        this.models = models;
        this.settings = settings;
    }

    public record Report(int available, int estimated, int includedTurns, String coverage, Usage lastUsage) {}

    public record Compaction(boolean automatic, boolean summarized, boolean canCompact, Status active) {}

    public record Details(int available, int estimated, int includedTurns, String coverage, Usage lastUsage,
                          Compaction compaction) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 3)
    public Details inspect(String owner, String sessionId, String modelId) {
        var session = mapper.session(sessionId, owner);
        if (session == null) throw new ChatFailure(ChatError.NOT_FOUND);
        var selected = models.currentText(modelId);
        int available = selected.inputBudget(settings).available();
        String version = selected.selection().modelVersion();
        int limit = settings.maxHistoryScan();
        // Fetch one extra size, not an extra body, to distinguish a full page from omitted history.
        var sizes = mapper.turnSizes(sessionId, 0, session.nextMessageSeq(), limit + 1, false);
        int cost = 0;
        Compaction compaction = null;
        if (config.enabled()) {
            var summary = jobs.summary(sessionId);
            var active = jobs.status(sessionId, owner, null);
            boolean canCompact = active == null && planner.plan(sessionId, summary, sizes, selected, false).skip() == null;
            if (summary != null && summary.provider().equals(selected.selection().provider()) && !sizes.isEmpty()) {
                var first = sizes.getFirst();
                int latest = ChatContextService.historyCost(first, version);
                int weight = CompactionPlanner.summaryCost(summary);
                if (first.questionSeq() > summary.coveredQuestionSeq() && weight <= available - latest) {
                    cost = weight;
                    sizes = sizes.stream().takeWhile(t -> t.questionSeq() > summary.coveredQuestionSeq()).toList();
                }
            }
            compaction = new Compaction(config.automatic(), cost > 0, canCompact, active);
        }
        var report = estimate(sizes, limit, available - cost, mapper.lastUsage(sessionId), version);
        return new Details(available, report.estimated() + cost, report.includedTurns(), report.coverage(),
                report.lastUsage(), compaction);
    }

    static Report estimate(List<TurnSize> sizes, int limit, int available, Usage usage, String version) {
        int used = 0;
        int count = 0;
        for (var turn : sizes) {
            if (count == limit) return new Report(available, used, count, "SCAN_LIMIT", usage);
            int cost = ChatContextService.historyCost(turn, version);
            if (cost > available - used) {
                return new Report(available, used, count, count == 0 ? "TURN_TOO_LARGE" : "CAPACITY", usage);
            }
            used += cost;
            count++;
        }
        return new Report(available, used, count, "COMPLETE", usage);
    }
}
