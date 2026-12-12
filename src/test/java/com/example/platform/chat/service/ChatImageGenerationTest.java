package com.example.platform.chat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.platform.chat.config.ChatCatalog;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatInputs.Selection;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.domain.ChatRunStatus;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.concurrent.CancellationException;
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
