package com.example.platform.chat.service;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatFileType;
import com.example.platform.chat.domain.ChatInputs;
import com.example.platform.chat.domain.ChatState.Input;
import com.example.platform.chat.domain.ChatState.Run;
import com.example.platform.chat.mapper.ChatMapper;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile(ChatSettings.PROFILE)
public class ChatContextService {
    private static final int MESSAGE_OVERHEAD = 8;
    private static final int TEXT_FILE_OVERHEAD = 64;
    private static final String ATTACHMENT_PROMPT = "请概述这些附件的主要内容";
    private final ChatMapper mapper;
    private final ChatSettings settings;
    private final ChatFiles files;

    public ChatContextService(ChatMapper mapper, ChatSettings settings, ChatFiles files) {
        this.files = files;
        this.mapper = mapper;
        this.settings = settings;
    }

    public void validateQuestion(String text, boolean attached) {
        if (text == null || (!attached && text.isBlank()) || bytes(text) > settings.maxInputBytes()
                || weight(text) > capacity(settings)) {
            throw new ChatFailure(ChatError.INVALID_INPUT);
        }
    }

    private static String prompt(String text) {
        return text.isBlank() ? ATTACHMENT_PROMPT : text;
    }

    /** Current turn after reserving the system prompt, the output and message framing. */
    public record InputBudget(int available, int imageCost, int textFileOverhead, int defaultPromptBytes) {}

    static InputBudget inputBudget(ChatSettings settings, int imageCost) {
        return new InputBudget(Math.max(0, capacity(settings) - MESSAGE_OVERHEAD), imageCost,
                TEXT_FILE_OVERHEAD, bytes(ATTACHMENT_PROMPT));
    }

    static int remaining(ChatSettings settings, String text, List<ChatInputs.Stored> attachments, int imageBudget) {
        long budget = (long) capacity(settings) - weight(prompt(text));
        for (var file : attachments) {
            budget -= switch (ChatFileType.of(file.fileName()).kind()) {
                case IMAGE -> imageBudget;
                case TEXT -> file.byteSize() + TEXT_FILE_OVERHEAD;
                // Files API expands references upstream. Archive bytes do not measure parsed tokens.
                case DOCUMENT -> TEXT_FILE_OVERHEAD;
            };
        }
        if (budget < 0) throw new ChatFailure(ChatError.CONTEXT_LIMIT);
        return (int) budget;
    }

    List<Input> build(Run run, String owner, ChatModels.Resolved selected, Runnable checkActive,
                      DeepSeekFiles.Batch uploads) throws InterruptedException {
        var current = mapper.message(run.userMessageId());
        var attachments = files.resolve(owner, run.sessionId(), ChatInputs.ids(current.attachmentIds()), selected.choice(), false);
        String question = prompt(current.body());
        int remaining = remaining(settings, question, attachments, selected.target().imageBudget());
        List<Map<String, Object>> parts = new ArrayList<>();
        parts.add(Map.of("type", "text", "text", question));
        for (var file : attachments) {
            checkActive.run();
            var type = ChatFileType.of(file.fileName());
            byte[] data = files.read(file);
            switch (type.kind()) {
                case IMAGE -> {
                    String mime = type == ChatFileType.JPEG ? "image/jpeg" : "image/png";
                    String url = "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(data);
                    parts.add(Map.of("type", "image_url", "image_url", Map.of("url", url)));
                }
                case TEXT -> parts.add(Map.of("type", "text", "text", "附件内容：\n" + new String(data, StandardCharsets.UTF_8)));
                case DOCUMENT -> {
                    String id = uploads.upload(type, data, selected.choice().supportsMultimodal());
                    parts.add(Map.of("type", "file", "file_id", id));
                }
            }
        }
        var result = new ArrayList<Input>();
        for (var turn : mapper.completedTurns(run.sessionId(), current.messageSeq(), settings.maxHistoryScan())) {
            String prior = turn.withFiles() ? turn.question() + "（历史附件未重发）" : turn.question();
            int cost = weight(prior) + weight(turn.answer());
            if (cost > remaining) {
                break;
            }
            remaining -= cost;
            result.add(new Input("assistant", turn.answer()));
            result.add(new Input("user", prior));
        }
        Collections.reverse(result);
        if (!settings.systemPrompt().isBlank()) {
            result.addFirst(new Input("system", settings.systemPrompt()));
        }
        result.add(new Input("user", attachments.isEmpty() ? question : parts));
        return List.copyOf(result);
    }

    private static int capacity(ChatSettings settings) {
        return settings.contextTokens() - settings.maxOutputTokens() - weight(settings.systemPrompt()) - MESSAGE_OVERHEAD;
    }

    private static int weight(String text) {
        // Conservative byte-level estimate. Leave provider-specific margin in the configured budget.
        return bytes(text) + MESSAGE_OVERHEAD;
    }

    private static int bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }
}
