package com.example.platform.chat.service.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatDeliveryMode;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatInputs.Selection;
import com.example.platform.chat.domain.ChatInputs.Stored;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Finalized;
import com.example.platform.chat.domain.ChatState.Lease;
import com.example.platform.chat.domain.ChatState.Run;
import com.example.platform.chat.domain.ChatState.Snapshot;
import com.example.platform.chat.domain.ChatState.Usage;
import com.example.platform.chat.provider.ChatModel;
import com.example.platform.chat.redis.RedisChatEventStore;
import com.example.platform.chat.redis.RedisChatQuota;
import com.example.platform.chat.service.context.ChatCompactionService;
import com.example.platform.chat.service.context.ChatContextService;
import com.example.platform.chat.service.model.ChatModels;
import com.example.platform.chat.service.model.ChatPrompt;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ChatGenerationServiceTest {
    private final ChatRunTransactions tx = mock(ChatRunTransactions.class);
    private final ChatModel model = mock(ChatModel.class);
    private final ChatCompactionService compaction = mock(ChatCompactionService.class);
    private final Instant expiry = Instant.now().plusSeconds(60);
    private ChatGenerationService generation;

    @BeforeEach
    void setup() {
        var settings = mock(ChatSettings.class);
        when(settings.generationSlots()).thenReturn(2);
        when(settings.pendingSlots()).thenReturn(1);
        when(settings.attachmentSlots()).thenReturn(1);
        when(settings.maxOutputBytes()).thenReturn(1024);
        when(settings.modelIdle()).thenReturn(Duration.ofSeconds(30));
        var now = LocalDateTime.now();
        when(tx.claim(anyString(), anyString())).thenReturn(new Lease(now, now.plusSeconds(30), now.plusSeconds(60)));
        var run = mock(Run.class);
        when(run.outputType()).thenReturn(ChatOutputType.TEXT);
        when(run.sessionId()).thenReturn("session");
        when(tx.run(anyString())).thenReturn(run);
        var models = mock(ChatModels.class);
        var selection = new Selection("default", "test", "test", "v1", null, ChatOutputType.TEXT);
        var selected = new ChatModels.Resolved(selection, null, null);
        when(models.forRun(anyString())).thenReturn(selected);
        var context = mock(ChatContextService.class);
        var prompt = new ChatPrompt(List.of(), "q", List.of(mock(Stored.class)), "", 0, null);
        when(context.build(run, "owner", selected, "")).thenReturn(prompt);
        var metrics = new SimpleMeterRegistry();
        var events = mock(RedisChatEventStore.class);
        var text = new ChatTextOutput(tx, events, settings, metrics);
        generation = new ChatGenerationService(tx, context, mock(RedisChatQuota.class), model,
                settings, models, null, text, metrics, compaction, events);
    }

    @AfterEach
    void shutdown() {
        generation.shutdown();
    }

    private CountDownLatch submit(String id, ChatModel.Call call) throws InterruptedException {
        when(model.open(eq(id), any(), any(), anyLong(), any(), any())).thenReturn(call);
        var done = new CountDownLatch(1);
        generation.enqueue(id, "owner", expiry, done::countDown);
        return done;
    }

    @Test
    void outputLimitClosesStreamAndReleasesAttachmentPermitBeforeSlowFinish() throws Exception {
        var finishing = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        when(tx.finish(eq("first"), anyString(), any())).thenAnswer(invocation -> {
            finishing.countDown();
            resume.await(10, TimeUnit.SECONDS);
            return null;
        });
        var first = mock(ChatModel.Call.class);
        when(first.next(any())).thenReturn(new ChatModel.Delta("x".repeat(1025)));
        var second = mock(ChatModel.Call.class);
        when(second.next(any())).thenAnswer(invocation -> {
            generation.stopLocal("second");
            return null;
        });
        var done = submit("first", first);
        try {
            assertThat(finishing.await(3, TimeUnit.SECONDS)).isTrue();
            verify(first).close();
            assertThat(submit("second", second).await(3, TimeUnit.SECONDS)).isTrue();
            verify(second).close();
            verify(tx, never()).finish(eq("second"), anyString(), any());
        } finally {
            resume.countDown();
        }
        assertThat(done.await(3, TimeUnit.SECONDS)).isTrue();
        verify(tx).finish(eq("first"), anyString(), eq(RunOutcome.text(ChatRunStatus.INTERRUPTED,
                ChatError.OUTPUT_LIMIT, new Snapshot(1, "x".repeat(1024)), null, null, null)));
    }

    @Test
    void closeFailurePreservesCompletedAnswerAndFinishesOnce() throws Exception {
        var call = mock(ChatModel.Call.class);
        var usage = new Usage(10, 2, 12);
        when(call.next(any())).thenReturn(new ChatModel.Delta("ok"),
                new ChatModel.End(ChatRunStatus.COMPLETED, null, usage, "provider"));
        doThrow(new IllegalStateException("cleanup failed")).when(call).close();
        when(tx.finish(eq("run"), anyString(), any())).thenReturn(
                new Finalized("run", ChatRunStatus.COMPLETED, ChatDeliveryMode.STREAM, null, true, null));

        assertThat(submit("run", call).await(3, TimeUnit.SECONDS)).isTrue();
        var outcome = ArgumentCaptor.forClass(RunOutcome.class);
        verify(tx).finish(eq("run"), anyString(), outcome.capture());
        assertThat(outcome.getValue()).isEqualTo(RunOutcome.text(ChatRunStatus.COMPLETED,
                null, new Snapshot(1, "ok"), usage, "provider", null));
        verify(call).close();
        verify(compaction).afterAnswer("owner", expiry, "session", "run", "default", "v1");
    }
}
