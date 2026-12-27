package com.example.platform.chat.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ChatErrorContractTest {
    @Test
    void publishedHttpAndTaskCodesStayStable() {
        assertThat(ChatError.INVALID_INPUT.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(ChatError.DEPENDENCY_UNAVAILABLE.code()).isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(ChatError.values()).extracting(ChatError::code).doesNotHaveDuplicates();
        for (String code : List.of(
                "NOT_FOUND", "UNSUPPORTED_FILE", "ATTACHMENT_UNAVAILABLE", "PROVIDER_BLOCKED", "CONFIRM_PROVIDER",
                "MODEL_CHANGED", "SESSION_BUSY", "KEY_CONFLICT", "RETRY_NOT_ALLOWED", "TOO_MANY_REQUESTS", "SYSTEM_BUSY",
                "QUEUE_TIMEOUT", "EXECUTOR_REJECTED", "USER_CANCELLED", "LEASE_EXPIRED", "DOCUMENT_TIMEOUT",
                "MODEL_TIMEOUT", "OUTPUT_LIMIT", "CONTEXT_LIMIT", "MODEL_REFUSED", "MODEL_ERROR", "STREAM_BROKEN",
                "UNKNOWN_FINISH", "GENERATION_PAUSED")) {
            assertThat(ChatError.valueOf(code).code()).isEqualTo(code);
        }
    }
}
