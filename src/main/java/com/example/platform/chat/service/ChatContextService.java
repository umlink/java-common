package com.example.platform.chat.service;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatState.Input;
import com.example.platform.chat.domain.ChatState.Run;
import com.example.platform.chat.mapper.ChatMapper;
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
    private final ChatMapper mapper;
    private final ChatSettings settings;

    public ChatContextService(ChatMapper mapper, ChatSettings settings) {
        this.mapper = mapper;
        this.settings = settings;
    }

    public void validateQuestion(String text) {
        if (text == null || text.isBlank() || bytes(text) > settings.maxInputBytes()
                || weight(text) > capacity()) {
            throw new ChatFailure(ChatError.INVALID_INPUT);
        }
    }

    List<Input> build(Run run) {
        var current = mapper.message(run.userMessageId());
        int remaining = capacity() - weight(current.body());
        if (remaining < 0) {
            throw new ChatFailure(ChatError.CONTEXT_LIMIT);
        }
        var result = new ArrayList<Input>();
        for (var turn : mapper.completedTurns(run.sessionId(), current.messageSeq(), settings.maxHistoryScan())) {
            int cost = weight(turn.question()) + weight(turn.answer());
            if (cost > remaining) {
                break;
            }
            remaining -= cost;
            result.add(new Input("assistant", turn.answer()));
            result.add(new Input("user", turn.question()));
        }
        Collections.reverse(result);
        if (!settings.systemPrompt().isBlank()) {
            result.addFirst(new Input("system", settings.systemPrompt()));
        }
        result.add(new Input("user", current.body()));
        return List.copyOf(result);
    }

    private int capacity() {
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
