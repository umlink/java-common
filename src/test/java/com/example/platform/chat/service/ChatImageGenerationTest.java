package com.example.platform.chat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.platform.chat.config.ChatCatalog;
import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatDeliveryMode;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatInputs.Selection;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Lease;
import com.example.platform.chat.domain.ChatState.Run;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class ChatImageGenerationTest {
    private final OpenAiImageModel model = mock(OpenAiImageModel.class);
    private final ChatFiles files = mock(ChatFiles.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final ChatImageGeneration images = new ChatImageGeneration(model, files, metrics);
    private final ChatCatalog.Target target = mock(ChatCatalog.Target.class);
    private final ChatModels.Resolved selected = new ChatModels.Resolved(
            new Selection("studio", "Studio", "test", "v1", null, ChatOutputType.IMAGE), target, null);
    private final byte[] bytes = {1, 2};

    @Test
    void cancellationOnAnotherNodeDuringAdmissionPreventsProviderCall() throws Exception {
        var tx = mock(ChatRunTransactions.class);
        var redis = mock(ChatRedis.class);
        var models = mock(ChatModels.class);
        var settings = mock(ChatSettings.class);
        when(settings.generationSlots()).thenReturn(1);
        when(settings.pendingSlots()).thenReturn(1);
        var worker = new AtomicReference<String>();
        var status = new AtomicReference<>(ChatRunStatus.RUNNING);
        var now = LocalDateTime.now();
        when(tx.claim(eq("r"), anyString())).thenAnswer(invocation -> {
            worker.set(invocation.getArgument(1));
            return new Lease(now, now.plusSeconds(30), now.plusSeconds(60));
        });
        when(tx.run("r")).thenAnswer(invocation -> new Run("r", "s", "question", "answer", "key", "hash",
                status.get(), worker.get(), null, now.plusSeconds(30), now.plusSeconds(60), 0,
                ChatDeliveryMode.STREAM, null, ChatOutputType.IMAGE, null));
        when(tx.prompt("question")).thenReturn("prompt");
        when(models.forRun("r")).thenReturn(selected);
        when(redis.mayStart()).thenAnswer(invocation -> {
            status.set(ChatRunStatus.CANCELLED);
            return true;
        });
        var generation = new ChatGenerationService(tx, null, redis, null, settings, models, images, null, metrics, null);
        try {
            var done = new CountDownLatch(1);
            generation.enqueue("r", "owner", Instant.now().plusSeconds(60), done::countDown);
            assertThat(done.await(3, TimeUnit.SECONDS)).isTrue();
            verify(redis).mayStart();
            verify(tx).finish("r", worker.get(), ChatRunStatus.INTERRUPTED, ChatError.GENERATION_PAUSED,
                    null, null, null, null);
            verifyNoInteractions(model, files);
        } finally {
            generation.shutdown();
        }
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
                .isEqualTo(new ChatImageGeneration.Result(ChatRunStatus.FAILED, ChatError.MODEL_ERROR, "provider", null));
        assertThat(metrics.get("chat.image.requests").tag("model", "studio").counter().count()).isOne();
    }
}
