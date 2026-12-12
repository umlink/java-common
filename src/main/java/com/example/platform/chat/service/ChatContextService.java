package com.example.platform.chat.service;

import com.example.platform.chat.config.ChatCatalog.Limits;
import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.config.CompactionSettings;
import com.example.platform.chat.domain.ChatCompaction.Summary;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatFileType;
import com.example.platform.chat.domain.ChatInputs;
import com.example.platform.chat.domain.ChatState.Input;
import com.example.platform.chat.domain.ChatState.Run;
import com.example.platform.chat.domain.ChatState.Turn;
import com.example.platform.chat.mapper.ChatMapper;
import com.example.platform.chat.mapper.CompactionMapper;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile(ChatSettings.PROFILE)
public class ChatContextService {
    private static final int MESSAGE_OVERHEAD = 8;
    private static final int FIRST_HISTORY_BATCH = 8;
    private static final int TEXT_FILE_OVERHEAD = 64;
    private static final String HISTORY_ATTACHMENT = "（历史附件未重发）";
    private static final String ATTACHMENT_PROMPT = "请概述这些附件的主要内容";
    private static final String CONTINUE_PROMPT = "请从上条回答的末尾紧接着续写，只输出后续内容，不重复已输出的文字。";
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
        if (text == null || (!attached && text.isBlank()) || bytes(text) > settings.maxInputBytes()) {
            throw new ChatFailure(ChatError.INVALID_INPUT);
        }
    }

    private static String prompt(String text) {
        return text.isBlank() ? ATTACHMENT_PROMPT : text;
    }

    /** Current turn after reserving the system prompt, the output and message framing. */
    public record InputBudget(int available, int imageCost, int textFileOverhead, int defaultPromptBytes) {}

    static InputBudget inputBudget(String systemPrompt, Limits limits, int imageCost) {
        int capacity = limits.contextTokens() - limits.outputReserve() - weight(systemPrompt) - 2 * MESSAGE_OVERHEAD;
        return new InputBudget(Math.max(0, capacity), imageCost,
                TEXT_FILE_OVERHEAD, bytes(ATTACHMENT_PROMPT));
    }

    static int remaining(InputBudget input, String text, List<ChatInputs.Stored> attachments, String prefix) {
        long budget = (long) input.available() - bytes(prompt(text));
        if (!prefix.isEmpty()) budget -= weight(prefix) + weight(CONTINUE_PROMPT);
        for (var file : attachments) {
            budget -= switch (ChatFileType.of(file.fileName()).kind()) {
                case IMAGE -> input.imageCost();
                case TEXT -> file.byteSize() + TEXT_FILE_OVERHEAD;
                // Files API expands references upstream. Archive bytes do not measure parsed tokens.
                case DOCUMENT -> TEXT_FILE_OVERHEAD;
            };
        }
        if (budget < 0) throw new ChatFailure(ChatError.CONTEXT_LIMIT);
        return (int) budget;
    }

    record Context(List<Input> history, String question, List<ChatInputs.Stored> attachments, String prefix,
                   long checkAfterBytes) {
        List<Input> messages(Object content) {
            var result = new ArrayList<>(history);
            result.add(new Input("user", content));
            if (!prefix.isEmpty()) {
                result.add(new Input("assistant", prefix));
                result.add(new Input("user", CONTINUE_PROMPT));
            }
            return result;
        }
    }

    Context build(Run run, String owner, ChatModels.Resolved selected, String prefix) {
        var current = mapper.message(run.userMessageId());
        var attachments = files.resolve(owner, run.sessionId(), ChatInputs.ids(current.attachmentIds()), selected.choice(), false);
        String question = prompt(current.body());
        var budget = selected.inputBudget(settings);
        int remaining = remaining(budget, question, attachments, prefix);
        var result = new ArrayList<Input>();
        Summary summary = compaction.enabled() ? summaries.summary(run.sessionId()) : null;
        if (summary != null && (summary.coveredQuestionSeq() >= current.messageSeq()
                || !summary.provider().equals(selected.selection().provider()))) summary = null;
        var window = addHistory(result, run.sessionId(), current.messageSeq(), remaining, summary);
        // Fast path: no background lookup for a complete, low-occupancy history.
        long checkAfterBytes = Long.MAX_VALUE;
        if (compaction.enabled() && compaction.automatic() && current.messageSeq() > 1) {
            long trigger = ((long) budget.available() * compaction.triggerPercent() + 99) / 100;
            int currentCost = turnCost(bytes(current.body()) + bytes(prefix), !attachments.isEmpty());
            checkAfterBytes = window.checkEarlier() ? 0 : trigger - window.used() - currentCost;
        }
        Collections.reverse(result);
        if (!settings.systemPrompt().isBlank()) {
            result.addFirst(new Input("system", settings.systemPrompt()));
        }
        return new Context(List.copyOf(result), question, List.copyOf(attachments), prefix, checkAfterBytes);
    }

    private record Window(int used, boolean checkEarlier) {}

    // Most prompts only use the newest few turns. Grow the page for histories of short replies.
    private Window addHistory(List<Input> result, String session, long before, int remaining, Summary summary) {
        int initial = remaining;
        boolean more = before > 1;
        long after = summary == null ? 0 : summary.coveredQuestionSeq();
        int left = settings.maxHistoryScan();
        int batch = FIRST_HISTORY_BATCH;
        history: while (left > 0 && before > 1 && remaining >= 2 * MESSAGE_OVERHEAD) {
            int limit = Math.min(batch, left);
            var turns = mapper.completedTurns(session, after, before, limit);
            if (summary != null && result.isEmpty()) {
                int cost = CompactionPlanner.summaryCost(summary);
                if (turns.isEmpty() || cost > remaining - turnCost(turns.getFirst())) {
                    // Give the latest complete pair priority and restore the original lower bound.
                    summary = null;
                    after = 0;
                    continue;
                }
                remaining -= cost;
            }
            for (var turn : turns) {
                int cost = turnCost(turn);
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

    static int turnCost(Turn turn) {
        return turnCost(bytes(turn.question()) + bytes(turn.answer()), turn.withFiles());
    }

    static int turnCost(int textBytes, boolean withFiles) {
        return textBytes + 2 * MESSAGE_OVERHEAD + (withFiles ? bytes(HISTORY_ATTACHMENT) : 0);
    }

    static int weight(String text) {
        // Conservative byte-level estimate. Leave provider-specific margin in the configured budget.
        return bytes(text) + MESSAGE_OVERHEAD;
    }

    static int bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }
}
