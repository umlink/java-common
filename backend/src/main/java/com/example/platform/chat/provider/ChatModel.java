package com.example.platform.chat.provider;

import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Input;
import com.example.platform.chat.domain.ChatState.Usage;
import com.example.platform.chat.service.model.ChatModels;
import com.example.platform.chat.service.model.ChatPrompt;
import java.time.Duration;
import java.util.List;

public interface ChatModel {
    /** Deadline uses System.nanoTime(). Closing the call also releases temporary provider files. */
    Call open(String runId, ChatPrompt input, ChatModels.Resolved resolved, long deadline,
              Runnable beforeSend, Runnable checkActive) throws InterruptedException;

    /** Historical text only. Never prepare or upload original attachments for a summary. */
    Call summarize(String jobId, List<Input> messages, ChatModels.Resolved model, Duration timeout, int maxTokens);

    interface Call extends AutoCloseable {
        Event next(Duration wait) throws InterruptedException;

        /** Snapshot the last reported counts and request ID without waiting for a final event. */
        End interrupted(ChatError reason);

        @Override
        void close();
    }

    sealed interface Event permits Delta, End, Activity {}

    enum Activity implements Event { REASONING }

    record Delta(String text) implements Event {}

    record End(ChatRunStatus status, ChatError error, Usage usage, String providerId, Integer reasoningTokens) implements Event {
        public End(ChatRunStatus status, ChatError error, Usage usage, String providerId) {
            this(status, error, usage, providerId, null);
        }
    }
}
