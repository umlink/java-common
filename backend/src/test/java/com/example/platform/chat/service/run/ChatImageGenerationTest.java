package com.example.platform.chat.service.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.example.platform.chat.config.ChatCatalog;
import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatDeliveryMode;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatInputs.Selection;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Finalized;
import com.example.platform.chat.domain.ChatState.Lease;
import com.example.platform.chat.domain.ChatState.Run;
import com.example.platform.chat.domain.ChatState.View;
import com.example.platform.chat.provider.openai.OpenAiImageModel;
import com.example.platform.chat.redis.RedisChatEventStore;
import com.example.platform.chat.redis.RedisChatQuota;
import com.example.platform.chat.service.file.ChatFiles;
import com.example.platform.chat.service.model.ChatModels;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.TransactionSystemException;

class ChatImageGenerationTest {
    private final OpenAiImageModel model = mock(OpenAiImageModel.class);
    private final ChatFiles files = mock(ChatFiles.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final ChatImageGeneration images = new ChatImageGeneration(model, files, metrics);
    private final ChatCatalog.Target target = mock(ChatCatalog.Target.class);
    private final ChatModels.Resolved selected = new ChatModels.Resolved(
            new Selection("studio", "Studio", "test", "v1", null, ChatOutputType.IMAGE), target, null);
    private final byte[] bytes = {1, 2};
    private final ChatRunTransactions tx = mock(ChatRunTransactions.class);
    private final RedisChatQuota quota = mock(RedisChatQuota.class);
    private String worker;
    private ChatRunStatus status = ChatRunStatus.RUNNING;

    private void allowClaim() {
        var now = LocalDateTime.now();
        when(tx.claim(eq("r"), anyString())).thenAnswer(invocation -> {
            worker = invocation.getArgument(1);
            var pending = new Run("r", "s", "question", "answer", "key", "hash", ChatRunStatus.PENDING, null,
                    now.plusSeconds(30), null, null, 0, ChatDeliveryMode.STREAM, null, ChatOutputType.IMAGE, null);
            return new ChatRunTransactions.Claim(pending, new Lease(now, now.plusSeconds(30), now.plusSeconds(60)));
        });
        when(tx.run("r")).thenAnswer(invocation -> new Run("r", "s", "question", "answer", "key", "hash",
                status, worker, null, now.plusSeconds(30), now.plusSeconds(60), 0,
                ChatDeliveryMode.STREAM, null, ChatOutputType.IMAGE, null));
        when(tx.prompt("question")).thenReturn("prompt");
    }

    private void runWorker() throws InterruptedException {
        var models = mock(ChatModels.class);
        var settings = mock(ChatSettings.class);
        when(settings.generationSlots()).thenReturn(1);
        when(settings.pendingSlots()).thenReturn(1);
        when(models.forRun("r")).thenReturn(selected);
        var generation = new ChatGenerationService(tx, null, quota, settings, models, images, null,
                metrics, null, mock(RedisChatEventStore.class));
        try {
            var done = new CountDownLatch(1);
            generation.enqueue("r", "owner", Instant.now().plusSeconds(60), done::countDown);
            assertThat(done.await(3, TimeUnit.SECONDS)).isTrue();
        } finally {
            generation.shutdown();
        }
    }

    @Test
    void cancellationOnAnotherNodeDuringAdmissionPreventsProviderCall() throws Exception {
        allowClaim();
        when(quota.mayStartRun("owner", "r")).thenAnswer(invocation -> {
            status = ChatRunStatus.CANCELLED;
            return true;
        });
        runWorker();
        verify(quota).mayStartRun("owner", "r");
        verify(tx).finish("r", worker, RunOutcome.interrupted(ChatError.GENERATION_PAUSED));
        verifyNoInteractions(model, files);
    }

    @Test
    void lostClaimAcknowledgementNeverStartsTheProvider() throws Exception {
        when(tx.claim(eq("r"), anyString())).thenThrow(new TransactionSystemException("lost claim reply"));
        runWorker();
        verify(tx).claim(eq("r"), anyString());
        verify(quota).releaseRun("owner", "r", false);
        verifyNoInteractions(model, files);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void lostFinishAcknowledgementOnlyRepeatsTheWriteIfStillRunning(boolean committed) throws Exception {
        allowClaim();
        when(quota.mayStartRun("owner", "r")).thenReturn(true);
        when(model.generate(eq("r"), eq(target), eq("prompt"), anyLong(), any()))
                .thenReturn(new OpenAiImageModel.Result(bytes, "provider", null));
        when(files.stageGenerated(eq("owner"), eq(bytes), any())).thenReturn("image");
        when(tx.finish(eq("r"), anyString(), eq(RunOutcome.image(ChatRunStatus.COMPLETED, null, "provider", "image"))))
                .thenThrow(new TransactionSystemException("lost finish reply"))
                .thenReturn(new Finalized("r", ChatRunStatus.COMPLETED, ChatDeliveryMode.STREAM, null, true, null));
        var current = mock(View.class);
        when(current.status()).thenReturn(committed ? ChatRunStatus.COMPLETED : ChatRunStatus.RUNNING);
        when(tx.view("r", null)).thenReturn(current);

        runWorker();
        var order = inOrder(tx);
        order.verify(tx).finish("r", worker, RunOutcome.image(ChatRunStatus.COMPLETED, null, "provider", "image"));
        order.verify(tx).view("r", null);
        if (!committed) {
            order.verify(tx).finish("r", worker, RunOutcome.image(ChatRunStatus.COMPLETED, null, "provider", "image"));
        }
        order.verifyNoMoreInteractions();
        verify(model).generate(eq("r"), eq(target), eq("prompt"), anyLong(), any());
        verify(files).stageGenerated(eq("owner"), eq(bytes), any());
        verifyNoMoreInteractions(model, files);
    }

    @Test
    void cancellationDuringProviderCallPreventsStaging() throws Exception {
        Runnable stopped = () -> { throw new CancellationException(); };
        when(model.generate("id", target, "prompt", 10, stopped))
                .thenReturn(new OpenAiImageModel.Result(bytes, "provider", null));
        assertThatThrownBy(() -> images.generate("id", "owner", selected, "prompt", 10, stopped))
                .isInstanceOf(CancellationException.class);
        verifyNoInteractions(files);
    }

    @Test
    void malformedImageIsAModelFailureAndCannotBeAttached() throws Exception {
        Runnable active = () -> {};
        when(model.generate("id", target, "prompt", 10, active))
                .thenReturn(new OpenAiImageModel.Result(bytes, "provider", null));
        when(files.stageGenerated("owner", bytes, active)).thenThrow(new ChatFailure(ChatError.UNSUPPORTED_FILE));
        assertThat(images.generate("id", "owner", selected, "prompt", 10, active))
                .isEqualTo(RunOutcome.image(ChatRunStatus.FAILED, ChatError.MODEL_ERROR, "provider", null));
        assertThat(metrics.get("chat.image.requests").tag("model", "studio").counter().count()).isOne();
    }
}
