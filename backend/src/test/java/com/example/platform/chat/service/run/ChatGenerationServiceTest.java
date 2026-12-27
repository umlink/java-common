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
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatDeliveryMode;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatInputs.Options;
import com.example.platform.chat.domain.ChatInputs.Selection;
import com.example.platform.chat.domain.ChatInputs.Stored;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Accepted;
import com.example.platform.chat.domain.ChatState.Finalized;
import com.example.platform.chat.domain.ChatState.Lease;
import com.example.platform.chat.domain.ChatState.Run;
import com.example.platform.chat.domain.ChatState.Session;
import com.example.platform.chat.domain.ChatState.Snapshot;
import com.example.platform.chat.domain.ChatState.Usage;
import com.example.platform.chat.domain.ChatState.View;
import com.example.platform.chat.mapper.ChatMapper;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.TransactionSystemException;

class ChatGenerationServiceTest {
    private final ChatRunTransactions tx = mock(ChatRunTransactions.class);
    private final RedisChatQuota quota = mock(RedisChatQuota.class);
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
        var run = mock(Run.class);
        when(run.outputType()).thenReturn(ChatOutputType.TEXT);
        when(run.sessionId()).thenReturn("session");
        var lease = new Lease(now, now.plusSeconds(30), now.plusSeconds(60));
        when(tx.claim(anyString(), anyString())).thenReturn(new ChatRunTransactions.Claim(run, lease));
        var models = mock(ChatModels.class);
        var selection = new Selection("default", "test", "test", "v1", null, ChatOutputType.TEXT);
        var selected = new ChatModels.Resolved(selection, null, null);
        when(models.forRun(anyString())).thenReturn(selected);
        var context = mock(ChatContextService.class);
        var prompt = new ChatPrompt(List.of(), "q", List.of(mock(Stored.class)), "", 0, null);
        when(context.build(run, "owner", selected, "")).thenReturn(prompt);
        var metrics = new SimpleMeterRegistry();
        var events = mock(RedisChatEventStore.class);
        var text = new ChatTextOutput(tx, events, settings, metrics, model);
        generation = new ChatGenerationService(tx, context, quota, settings,
                models, null, text, metrics, compaction, events);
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
    void lateRenewalCannotReactivateAStoppedRun() {
        var now = LocalDateTime.now();
        var lease = new Lease(now, now.plusSeconds(30), now.plusSeconds(120));
        long start = System.nanoTime();
        var local = new GenerationLease(start, lease);
        long due = start + Duration.ofSeconds(ChatSettings.RENEW_SECONDS).toNanos();
        assertThat(local.beginRenewal(due)).isTrue();
        assertThat(local.beginRenewal(due)).isFalse();

        local.stop();
        local.confirm(due, lease);
        local.endRenewal();
        assertThat(local.valid()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rejectedSubmissionReleasesQuotaOnceEvenWhenTheQueueDeadlineHasPassed(boolean expired) {
        var mapper = mock(ChatMapper.class);
        var now = LocalDateTime.now();
        var pending = new Run("r", "s", "u", "a", "key", "hash", ChatRunStatus.PENDING, null,
                expired ? now : now.plusSeconds(1), null, null, 0, ChatDeliveryMode.STREAM, null, ChatOutputType.TEXT, null);
        when(mapper.run("r")).thenReturn(pending);
        when(mapper.lockRun("r")).thenReturn(pending);
        when(mapper.lockSession("s", null)).thenReturn(new Session("s", "owner", "", now, now, "r", 3));
        when(mapper.databaseNow()).thenReturn(now);
        var transactions = new ChatRunTransactions(mapper, null, null, null, null);
        when(tx.accept(any(), anyString())).thenReturn(new Accepted("r", ChatRunStatus.PENDING, "u", "a", false));
        when(tx.reject("r")).thenAnswer(ignored -> transactions.reject("r"));
        var terminal = mock(View.class);
        when(terminal.status()).thenReturn(ChatRunStatus.INTERRUPTED);
        when(tx.view("r", "owner")).thenReturn(terminal);
        var runs = new ChatRunService(tx, mock(ChatContextService.class), generation, quota, null);
        generation.shutdown();

        runs.send("owner", expiry, "s", "key", "q", new Options(null, null, null, null, false));
        var reason = expired ? ChatError.QUEUE_TIMEOUT : ChatError.EXECUTOR_REJECTED;
        verify(mapper).finish("r", "INTERRUPTED", reason.code(), 0, null, null, null);
        verify(quota).releaseRun("owner", "r", false);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cancellingQueuedRunFreesCapacityEvenWhenCommitReplyIsLost(boolean lost) throws Exception {
        var runs = new ChatRunService(tx, null, generation, quota, null);
        var terminal = mock(View.class);
        when(terminal.status()).thenReturn(ChatRunStatus.CANCELLED);
        when(tx.view("queued", "owner")).thenReturn(terminal);
        if (lost) {
            when(tx.cancel("queued", "owner")).thenThrow(new TransactionSystemException("lost commit reply"));
        } else {
            when(tx.cancel("queued", "owner")).thenReturn(new Finalized("queued", ChatRunStatus.CANCELLED,
                    ChatDeliveryMode.STREAM, ChatError.USER_CANCELLED.code(), true, "owner"));
        }
        var resume = new CountDownLatch(1);
        when(tx.claim(anyString(), anyString())).thenAnswer(invocation -> {
            resume.await(10, TimeUnit.SECONDS);
            return null;
        });
        var releaseImageSlot = mock(Runnable.class);
        try {
            generation.enqueue("first", "another", expiry, () -> {});
            generation.enqueue("second", "another", expiry, () -> {});
            generation.enqueue("queued", "owner", expiry, releaseImageSlot);
            assertThat(generation.queueFull()).isTrue();
            assertThat(runs.cancel("owner", "queued")).isSameAs(terminal);
            assertThat(generation.queueFull()).isFalse();
            verify(releaseImageSlot).run();
            verify(quota).releaseRun("owner", "queued", false);
            verify(tx, never()).claim(eq("queued"), anyString());
        } finally {
            resume.countDown();
        }
    }

    @Test
    void remoteCancellationReleasesQuotaOnlyForAConfirmedPendingRun() {
        generation.reconcileCancellation("remote", "owner");
        verifyNoInteractions(quota);

        generation.onTerminal(new Finalized("queued", ChatRunStatus.CANCELLED,
                ChatDeliveryMode.STREAM, ChatError.USER_CANCELLED.code(), true, "owner"));
        verify(quota).releaseRun("owner", "queued", false);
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
        when(first.interrupted(ChatError.OUTPUT_LIMIT)).thenReturn(
                new ChatModel.End(ChatRunStatus.INTERRUPTED, ChatError.OUTPUT_LIMIT, null, null));
        var second = mock(ChatModel.Call.class);
        when(second.next(any())).thenAnswer(invocation -> {
            generation.onTerminal(new Finalized("second", ChatRunStatus.CANCELLED,
                    ChatDeliveryMode.STREAM, ChatError.USER_CANCELLED.code(), false, null));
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
