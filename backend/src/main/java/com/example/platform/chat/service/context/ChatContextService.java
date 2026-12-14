package com.example.platform.chat.service.context;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.config.CompactionSettings;
import com.example.platform.chat.domain.ChatCompaction.Summary;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatInputs;
import com.example.platform.chat.domain.ChatState.Input;
import com.example.platform.chat.domain.ChatState.Run;
import com.example.platform.chat.domain.ChatState.Turn;
import com.example.platform.chat.domain.ChatState.TurnSize;
import com.example.platform.chat.provider.ChatModel;
import com.example.platform.chat.mapper.ChatMapper;
import com.example.platform.chat.mapper.CompactionMapper;
import com.example.platform.chat.service.file.ChatFiles;
import com.example.platform.chat.service.model.ChatModels;
import com.example.platform.chat.service.model.ChatPrompt;
import com.example.platform.chat.service.model.PromptBudget;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile(ChatSettings.PROFILE)
public class ChatContextService {
    private static final int FIRST_HISTORY_BATCH = 8;
    private static final String HISTORY_ATTACHMENT = "（历史附件未重发）";
    private final ChatMapper mapper;
    private final ChatSettings settings;
    private final ChatFiles files;

    private final CompactionSettings compaction;
    private final CompactionMapper summaries;

    public ChatContextService(ChatMapper mapper, ChatSettings settings, ChatFiles files,
                              CompactionSettings compaction, CompactionMapper summaries) {
        this.compaction = compaction;
        this.summaries = summaries;
        this.files = files;
        this.mapper = mapper;
        this.settings = settings;
    }

    public void validateQuestion(String text, boolean attached) {
        if (text == null || (!attached && text.isBlank()) || PromptBudget.bytes(text) > settings.maxInputBytes()) {
            throw new ChatFailure(ChatError.INVALID_INPUT);
        }
    }

    public ChatPrompt build(Run run, String owner, ChatModels.Resolved selected, String prefix) {
        var current = mapper.message(run.userMessageId());
        var attachments = files.resolve(owner, run.sessionId(), ChatInputs.ids(current.attachmentIds()), selected.choice(), false);
        String question = PromptBudget.prompt(current.body());
        var budget = selected.inputBudget(settings);
        int remaining = PromptBudget.remaining(budget, question, attachments, prefix);
        var result = new ArrayList<Input>();
        Summary summary = compaction.enabled() ? summaries.summary(run.sessionId()) : null;
        if (summary != null && (summary.coveredQuestionSeq() >= current.messageSeq()
                || !summary.provider().equals(selected.selection().provider()))) summary = null;
        var window = addHistory(result, run.sessionId(), current.messageSeq(), remaining, summary,
                selected.selection().modelVersion());
        // Fast path: no background lookup for a complete, low-occupancy history.
        long checkAfterBytes = Long.MAX_VALUE;
        if (compaction.enabled() && compaction.automatic() && current.messageSeq() > 1) {
            long trigger = ((long) budget.available() * compaction.triggerPercent() + 99) / 100;
            int currentCost = turnCost(PromptBudget.bytes(current.body()) + PromptBudget.bytes(prefix), !attachments.isEmpty());
            checkAfterBytes = window.checkEarlier() ? 0 : trigger - window.used() - currentCost;
        }
        Collections.reverse(result);
        if (!settings.systemPrompt().isBlank()) {
            result.addFirst(new Input("system", settings.systemPrompt()));
        }
        return new ChatPrompt(List.copyOf(result), question, List.copyOf(attachments), prefix, window.used(), checkAfterBytes, files::read);
    }

    private record Window(int used, boolean checkEarlier) {}

    // Most prompts only use the newest few turns. Grow the page for histories of short replies.
    private Window addHistory(List<Input> result, String session, long before, int remaining, Summary summary,
                              String version) {
        int initial = remaining;
        boolean more = before > 1;
        long after = summary == null ? 0 : summary.coveredQuestionSeq();
        int left = settings.maxHistoryScan();
        int batch = FIRST_HISTORY_BATCH;
        history: while (left > 0 && before > 1 && remaining >= 2 * PromptBudget.MESSAGE_OVERHEAD) {
            int limit = Math.min(batch, left);
            var turns = mapper.completedTurns(session, after, before, limit);
            if (summary != null && result.isEmpty()) {
                int cost = CompactionPlanner.summaryCost(summary);
                if (turns.isEmpty() || cost > remaining - historyCost(turns.getFirst(), version)) {
                    // Give the latest complete pair priority and restore the original lower bound.
                    summary = null;
                    after = 0;
                    continue;
                }
                remaining -= cost;
            }
            for (var turn : turns) {
                int cost = historyCost(turn, version);
                if (cost > remaining) break history;
                remaining -= cost;
                result.add(new Input("assistant", turn.answer()));
                result.add(historyQuestion(turn));
            }
            if (turns.size() < limit) {
                more = false;
                break;
            }
            before = turns.getLast().questionSeq();
            left -= limit;
            batch *= 2;
        }
        if (summary != null && !result.isEmpty()) result.add(CompactionPlanner.history(summary));
        return new Window(initial - remaining, more);
    }

    static Input historyQuestion(Turn turn) {
        return new Input("user", turn.withFiles() ? turn.question() + HISTORY_ATTACHMENT : turn.question());
    }

    // Only the new pair will be replayed. The provider prompt already includes the window we sent.
    public Integer historyTokens(ChatPrompt input, ChatModel.End end, int answerBytes) {
        var usage = end.usage();
        if (usage == null || !input.attachments().isEmpty() || !input.prefix().isEmpty()
                || usage.promptTokens() == null || usage.completionTokens() == null) return null;
        int reasoning = end.reasoningTokens() == null ? 0 : end.reasoningTokens();
        int visible = usage.completionTokens() - reasoning;
        if (visible <= 0 || usage.promptTokens() <= 0) return null;
        int system = settings.systemPrompt().isBlank() ? 0 : PromptBudget.weight(settings.systemPrompt());
        long added = (long) usage.promptTokens() - input.historyCost() - system;
        // Bound errors from estimated history and provider-specific framing by the byte fallback.
        int question = PromptBudget.bytes(input.question());
        int framing = PromptBudget.MESSAGE_OVERHEAD;
        long user = added <= 0 ? question + framing : Math.clamp(added, framing, question + framing);
        return (int) user + framing + Math.min(visible, answerBytes);
    }

    static int historyCost(TurnSize turn, String version) {
        return turn.historyTokens() != null && version.equals(turn.modelVersion())
                ? turn.historyTokens() : turnCost(turn.textBytes(), turn.withFiles());
    }

    private static int historyCost(Turn turn, String version) {
        return turn.historyTokens() != null && version.equals(turn.modelVersion())
                ? turn.historyTokens() : turnCost(turn);
    }

    static int turnCost(Turn turn) {
        return turnCost(PromptBudget.bytes(turn.question()) + PromptBudget.bytes(turn.answer()), turn.withFiles());
    }

    static int turnCost(int textBytes, boolean withFiles) {
        return textBytes + 2 * PromptBudget.MESSAGE_OVERHEAD + (withFiles ? PromptBudget.bytes(HISTORY_ATTACHMENT) : 0);
    }
}
