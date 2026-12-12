package com.example.platform.h5.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.platform.chat.domain.ChatDeliveryMode;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.View;
import org.junit.jupiter.api.Test;

class ChatStreamContractTest {
    @Test
    void browserCursorIsDecimalAndNotTheRedisId() {
        assertThat(ChatStream.cursor(null)).isZero();
        assertThat(ChatStream.cursor("11")).isEqualTo(11);
        assertThatThrownBy(() -> ChatStream.cursor("11-0")).isInstanceOf(ChatFailure.class);
        assertThatThrownBy(() -> ChatStream.cursor("-1")).isInstanceOf(ChatFailure.class);
        assertThatThrownBy(() -> ChatStream.cursor("9223372036854775808")).isInstanceOf(ChatFailure.class);
    }

    @Test
    void terminalEventDoesNotEmitAnIdOrAnAdditionalTextBatch() {
        View view = new View("r1", "m1", ChatRunStatus.CANCELLED, ChatDeliveryMode.SNAPSHOT_ONLY,
                "saved prefix", 8, "USER_CANCELLED", null, null, null, null, ChatOutputType.TEXT, null, null, null, null);
        var pieces = ChatStream.terminal(view).build();
        assertThat(pieces).anyMatch(p -> p.getData() instanceof ChatStream.Terminal);
        assertThat(pieces).noneMatch(p -> p.getData() instanceof String value && value.contains("id:"));
        assertThat(pieces).noneMatch(p -> p.getData() instanceof ChatStream.Delta);
    }
}
