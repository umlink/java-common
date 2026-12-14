package com.example.platform.chat.service.model;

import com.example.platform.chat.config.ChatCatalog.Limits;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatFileType;
import com.example.platform.chat.domain.ChatInputs;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class PromptBudget {
    private PromptBudget() {}

    public static final int MESSAGE_OVERHEAD = 8;
    private static final int TEXT_FILE_OVERHEAD = 64;
    private static final String ATTACHMENT_PROMPT = "请概述这些附件的主要内容";
    static final String CONTINUE_PROMPT = "请从上条回答的末尾紧接着续写，只输出后续内容，不重复已输出的文字。";

    public static String prompt(String text) {
        return text.isBlank() ? ATTACHMENT_PROMPT : text;
    }

    /** Current turn after reserving the system prompt, the output and message framing. */
    public record InputBudget(int available, int imageCost, int textFileOverhead, int defaultPromptBytes) {}

    public static InputBudget inputBudget(String systemPrompt, Limits limits, int imageCost) {
        int capacity = limits.contextTokens() - limits.outputReserve() - weight(systemPrompt) - 2 * MESSAGE_OVERHEAD;
        return new InputBudget(Math.max(0, capacity), imageCost,
                TEXT_FILE_OVERHEAD, bytes(ATTACHMENT_PROMPT));
    }

    public static int remaining(InputBudget input, String text, List<ChatInputs.Stored> attachments, String prefix) {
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

    public static int weight(String text) {
        // Conservative byte-level estimate. Leave provider-specific margin in the configured budget.
        return bytes(text) + MESSAGE_OVERHEAD;
    }

    public static int bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }
}
