package com.example.platform.chat.service.run;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.provider.openai.OpenAiImageModel;
import com.example.platform.chat.service.file.ChatFiles;
import com.example.platform.chat.service.model.ChatModels;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.TimeUnit;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile(ChatSettings.PROFILE)
final class ChatImageGeneration {
    private final OpenAiImageModel images;
    private final ChatFiles files;
    private final MeterRegistry metrics;

    ChatImageGeneration(OpenAiImageModel images, ChatFiles files, MeterRegistry metrics) {
        this.images = images;
        this.files = files;
        this.metrics = metrics;
    }

    record Result(ChatRunStatus status, ChatError error, String requestId, String imageId) {}

    Result generate(String id, String owner, ChatModels.Resolved selected, String prompt,
                    long deadline, Runnable checkActive) throws InterruptedException {
        String modelId = selected.selection().modelId();
        metrics.counter("chat.image.requests", "model", modelId).increment();
        long started = System.nanoTime();
        OpenAiImageModel.Result result;
        String outcome = "CLOSED";
        try {
            result = images.generate(id, selected.target(), prompt, deadline, checkActive);
            outcome = result.error() == null ? "COMPLETED" : "FAILED";
        } finally {
            metrics.timer("chat.image.duration", "model", modelId, "outcome", outcome)
                    .record(System.nanoTime() - started, TimeUnit.NANOSECONDS);
        }
        checkActive.run();
        if (result.error() != null) {
            boolean failed = result.error() == ChatError.MODEL_ERROR || result.error() == ChatError.MODEL_REFUSED;
            return new Result(failed ? ChatRunStatus.FAILED : ChatRunStatus.INTERRUPTED,
                    result.error(), result.requestId(), null);
        }
        String imageId;
        try {
            imageId = files.stageGenerated(owner, result.bytes(), checkActive);
        } catch (ChatFailure failure) {
            boolean invalid = failure.error() == ChatError.UNSUPPORTED_FILE;
            return new Result(invalid ? ChatRunStatus.FAILED : ChatRunStatus.INTERRUPTED,
                    invalid ? ChatError.MODEL_ERROR : failure.error(), result.requestId(), null);
        }
        checkActive.run();
        return new Result(ChatRunStatus.COMPLETED, null, result.requestId(), imageId);
    }
}
