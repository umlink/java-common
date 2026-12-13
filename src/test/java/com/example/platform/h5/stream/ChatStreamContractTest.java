package com.example.platform.h5.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatDeliveryMode;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.StreamState;
import com.example.platform.chat.service.ChatRedis;
import com.example.platform.chat.service.ChatRunService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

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
    void admissionCannotExtendTheStreamDeadline() {
        var runs = mock(ChatRunService.class);
        var redis = mock(ChatRedis.class);
        var settings = mock(ChatSettings.class);
        when(settings.subscribers()).thenReturn(1);
        when(settings.streamTimeout()).thenReturn(Duration.ofMillis(20));
        when(runs.streamState("owner", "r", 0)).thenReturn(
                new StreamState("r", ChatRunStatus.RUNNING, ChatDeliveryMode.STREAM, null));
        doAnswer(invocation -> {
            Thread.sleep(30);
            return null;
        }).when(redis).reserveSubscription(eq("owner"), anyString(), anyLong());
        var stream = new ChatStream(runs, redis, settings);
        try {
            assertThatThrownBy(() -> stream.subscribe("owner", "r", Instant.now().plusSeconds(60), null, () -> true))
                    .isInstanceOfSatisfying(ChatFailure.class, error -> assertThat(error.error()).isEqualTo(ChatError.INVALID_INPUT));
            var slot = ArgumentCaptor.forClass(String.class);
            verify(redis).reserveSubscription(eq("owner"), slot.capture(), anyLong());
            verify(redis).releaseSubscription("owner", slot.getValue());
            verify(redis, never()).openStream(anyString());
        } finally {
            stream.shutdown();
        }
    }

    @Test
    void redisGapClosesReaderAndFreesTheOnlySubscriptionSlot() {
        var settings = mock(ChatSettings.class);
        when(settings.subscribers()).thenReturn(1);
        when(settings.streamTimeout()).thenReturn(Duration.ofSeconds(30));
        var runs = mock(ChatRunService.class);
        when(runs.streamState("owner", "r", 0)).thenReturn(
                new StreamState("r", ChatRunStatus.RUNNING, ChatDeliveryMode.STREAM, null));
        var redis = mock(ChatRedis.class);
        var first = mock(ChatRedis.StreamReader.class);
        var second = mock(ChatRedis.StreamReader.class);
        when(redis.openStream("r")).thenReturn(first, second);
        var gap = List.of(new ChatRedis.Event("2-0", "delta", "gap"));
        when(first.read("0-0")).thenReturn(gap);
        when(second.read("0-0")).thenReturn(gap);
        var stream = new ChatStream(runs, redis, settings);
        try {
            stream.subscribe("owner", "r", Instant.now().plusSeconds(60), null, () -> true);
            verify(redis, timeout(3000)).releaseSubscription(eq("owner"), anyString());
            verify(first).close();
            stream.subscribe("owner", "r", Instant.now().plusSeconds(60), null, () -> true);
            verify(redis, timeout(3000).times(2)).releaseSubscription(eq("owner"), anyString());
            verify(second).close();
        } finally {
            stream.shutdown();
        }
    }

    @Test
    void terminalEventDoesNotEmitAnIdOrAnAdditionalTextBatch() {
        var view = new StreamState("r1", ChatRunStatus.CANCELLED, ChatDeliveryMode.SNAPSHOT_ONLY,
                "USER_CANCELLED");
        var pieces = ChatStream.terminal(view).build();
        assertThat(pieces).anyMatch(p -> p.getData() instanceof ChatStream.Terminal);
        assertThat(pieces).noneMatch(p -> p.getData() instanceof String value && value.contains("id:"));
        assertThat(pieces).noneMatch(p -> p.getData() instanceof ChatStream.Delta);
    }
}
