package com.example.platform.chat.service;

import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Input;
import java.time.Duration;
import java.util.List;

public interface ChatModel {
    Call open(String runId, List<Input> input, ChatModels.Resolved resolved);

    interface Call extends AutoCloseable {
        Event next(Duration wait) throws InterruptedException;

        @Override
        void close();
    }

    sealed interface Event permits Delta, End, Activity {}

    enum Activity implements Event { REASONING }

    record Delta(String text) implements Event {}

    record End(ChatRunStatus status, ChatError error, Integer usage, String providerId) implements Event {}
}
