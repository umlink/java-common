package com.example.platform.chat.service.run;

import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Snapshot;
import com.example.platform.chat.domain.ChatState.Usage;

record RunOutcome(ChatRunStatus status, ChatError error, Snapshot snapshot, Usage usage,
                  String providerId, String imageId, Integer historyTokens) {
    static RunOutcome interrupted(ChatError reason) {
        return new RunOutcome(ChatRunStatus.INTERRUPTED, reason, null, null, null, null, null);
    }

    static RunOutcome cancelled() {
        return new RunOutcome(ChatRunStatus.CANCELLED, ChatError.USER_CANCELLED, null, null, null, null, null);
    }

    static RunOutcome image(ChatRunStatus status, ChatError error, String providerId, String imageId) {
        return new RunOutcome(status, error, null, null, providerId, imageId, null);
    }

    static RunOutcome text(ChatRunStatus status, ChatError error, Snapshot snapshot, Usage usage, String providerId,
                           Integer historyTokens) {
        return new RunOutcome(status, error, snapshot, usage, providerId, null, historyTokens);
    }
}
