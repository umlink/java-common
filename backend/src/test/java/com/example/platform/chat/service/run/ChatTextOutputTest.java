package com.example.platform.chat.service.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatDeliveryMode;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Snapshot;
import com.example.platform.chat.domain.ChatState.View;
import com.example.platform.chat.provider.ChatModel;
import com.example.platform.chat.redis.RedisChatEventStore;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionSystemException;

class ChatTextOutputTest {
    private final ChatRunTransactions tx = mock(ChatRunTransactions.class);
    private final RedisChatEventStore events = mock(RedisChatEventStore.class);
    private final ChatSettings settings = mock(ChatSettings.class);
    private final ChatModel.Call call = mock(ChatModel.Call.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final ChatTextOutput output = new ChatTextOutput(tx, events, settings, metrics);

    @Test
    void continuationMetersOnlyNewUtf8BytesAndNeverSplitsASupplementaryCharacter() throws Exception {
        when(settings.maxOutputBytes()).thenReturn(1024);
        String text = "界".repeat(340) + "a";
        when(call.next(any())).thenReturn(new ChatModel.Delta(text + "🌙"));
        var result = output.read("run", "node", "前文", call, System.nanoTime(), () -> {});
        assertThat(result.end().error()).isEqualTo(ChatError.OUTPUT_LIMIT);
        assertThat(result.generatedBytes()).isEqualTo(1021);
        assertThat(result.snapshot()).isEqualTo(new Snapshot(1, "前文" + text));
        verify(events).delta("run", 1, text);
        verifyNoMoreInteractions(events);
    }

    @Test
    void brokenStreamKeepsPublishedTextBeforeFirstPeriodicSave() throws Exception {
        when(settings.maxOutputBytes()).thenReturn(1024);
        when(settings.modelIdle()).thenReturn(Duration.ofSeconds(30));
        when(call.next(any())).thenReturn(new ChatModel.Delta("已收到"),
                new ChatModel.End(ChatRunStatus.INTERRUPTED, ChatError.STREAM_BROKEN, null, null));
        var result = output.read("run", "node", "", call, System.nanoTime(), () -> {});
        verify(events).delta("run", 1, "已收到");
        assertThat(result.snapshot()).isEqualTo(new Snapshot(1, "已收到"));
    }

    @Test
    void lostSnapshotAcknowledgementReadsTheCommittedVersionWithoutResendingTheDelta() throws Exception {
        when(settings.maxOutputBytes()).thenReturn(1024);
        when(settings.modelIdle()).thenReturn(Duration.ofSeconds(30));
        var snapshot = new Snapshot(1, "甲");
        doThrow(new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE)).when(events).delta("run", 1, "甲");
        when(tx.snapshot("run", "node", snapshot, ChatDeliveryMode.SNAPSHOT_ONLY))
                .thenThrow(new TransactionSystemException("lost commit reply"));
        View current = mock(View.class);
        when(current.status()).thenReturn(ChatRunStatus.RUNNING);
        when(current.snapshotSeq()).thenReturn(snapshot.seq());
        when(current.text()).thenReturn(snapshot.text());
        when(current.deliveryMode()).thenReturn(ChatDeliveryMode.SNAPSHOT_ONLY);
        when(tx.view("run", null)).thenReturn(current);
        when(call.next(any())).thenReturn(new ChatModel.Delta("甲"), new ChatModel.Delta("乙"),
                new ChatModel.End(ChatRunStatus.COMPLETED, null, null, null));
        var result = output.read("run", "node", "", call, System.nanoTime(), () -> {});
        assertThat(result.snapshot()).isEqualTo(new Snapshot(2, "甲乙"));
        verify(tx).snapshot("run", "node", snapshot, ChatDeliveryMode.SNAPSHOT_ONLY);
        verify(tx).view("run", null);
        verify(events).delta("run", 1, "甲");
        verifyNoMoreInteractions(events);
        assertThat(metrics.get("chat.delivery.degraded").counter().count()).isOne();
    }
}
