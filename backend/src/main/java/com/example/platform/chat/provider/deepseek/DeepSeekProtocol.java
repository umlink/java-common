package com.example.platform.chat.provider.deepseek;

import com.example.platform.chat.config.ChatCatalog.Target;
import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatFileType;
import com.example.platform.chat.service.model.ChatModels;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@Profile(ChatSettings.PROFILE)
public class DeepSeekProtocol {
    private static final Logger LOG = LoggerFactory.getLogger(DeepSeekProtocol.class);
    private static final int MAX_METADATA_BYTES = 16 * 1024;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final ObjectMapper json;
    private final MeterRegistry metrics;

    public DeepSeekProtocol(ObjectMapper json, MeterRegistry metrics) {
        this.metrics = metrics;
        this.json = json;
    }

    @PreDestroy
    public void shutdown() { http.shutdownNow(); }

    /** Only official targets accept the thinking override. Keep compatible endpoints unchanged. */
    public static void configureSummary(Target target, Map<String, Object> body) {
        if (target.officialDeepSeek()) {
            body.remove("reasoning_effort");
            body.put("thinking", Map.of("type", "disabled"));
        }
    }

    public Batch openBatch(ChatModels.Resolved model, long deadline, Runnable beforeSend, Runnable checkActive) {
        return new Batch(model, deadline, beforeSend, checkActive);
    }

    /** IDs belong to one generation attempt. Expiry covers a lost upload response or a process exit. */
    public final class Batch implements AutoCloseable {
        private final Target target;
        private final String modelId;
        private final long deadline;
        private final Runnable beforeSend;
        private final Runnable checkActive;
        private final List<String> ids = new ArrayList<>();

        private Batch(ChatModels.Resolved resolved, long deadline, Runnable beforeSend, Runnable checkActive) {
            this.target = resolved.target();
            this.modelId = resolved.selection().modelId();
            this.deadline = deadline;
            this.beforeSend = beforeSend;
            this.checkActive = checkActive;
        }

        public String upload(ChatFileType type, byte[] data, boolean images) throws InterruptedException {
            String purpose = switch (type) {
                case PDF, DOC, DOCX, PPT, PPTX -> images ? "rich_layout_recognition" : "text_recognition";
                case XLS, XLSX, EPUB, MOBI -> "user_data";
                default -> throw new ChatFailure(ChatError.UNSUPPORTED_FILE);
            };
            beforeSend.run();
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) throw new ChatFailure(ChatError.DOCUMENT_TIMEOUT);
            String boundary = UUID.randomUUID().toString();
            var request = request("").timeout(Duration.ofNanos(remaining))
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .POST(multipart(boundary, purpose, type, data)).build();
            var task = new FutureTask<>(() -> send(request));
            long started = System.nanoTime();
            String outcome = "failed";
            Thread.ofVirtual().name("chat-document-upload").start(task);
            try {
                while ((remaining = deadline - System.nanoTime()) > 0) {
                    checkActive.run();
                    try {
                        String id = task.get(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(ChatSettings.BATCH_MILLIS)),
                                TimeUnit.NANOSECONDS);
                        ids.add(id);
                        outcome = "ok";
                        return id;
                    } catch (TimeoutException waiting) {
                        // Parsing can outlast a lease renewal. Recheck cancellation and the round deadline.
                    }
                }
                throw new ChatFailure(ChatError.DOCUMENT_TIMEOUT);
            } catch (ExecutionException ex) {
                if (ex.getCause() instanceof HttpTimeoutException) throw new ChatFailure(ChatError.DOCUMENT_TIMEOUT);
                if (ex.getCause() instanceof ChatFailure failure) throw failure;
                throw new ChatFailure(ChatError.MODEL_ERROR);
            } finally {
                task.cancel(true);
                metrics.timer("chat.document.upload", "model", modelId, "purpose", purpose, "outcome", outcome)
                        .record(System.nanoTime() - started, TimeUnit.NANOSECONDS);
            }
        }

        private HttpRequest.Builder request(String suffix) {
            URI uri = URI.create(target.url()).resolve("../files" + suffix);
            return HttpRequest.newBuilder(uri).header("Authorization", "Bearer " + target.apiKey());
        }

        @Override
        public void close() {
            for (String id : ids) {
                var delete = request("/" + id).timeout(Duration.ofSeconds(5)).DELETE().build();
                try {
                    http.sendAsync(delete, HttpResponse.BodyHandlers.discarding()).whenComplete((response, failure) -> {
                        if (failure != null || response.statusCode() >= 300 && response.statusCode() != 404) {
                            LOG.warn("chat_document_delete_deferred_to_expiry");
                        }
                    });
                } catch (java.util.concurrent.RejectedExecutionException shutdown) {
                    LOG.warn("chat_document_delete_deferred_to_expiry");
                }
            }
        }
    }

    private static HttpRequest.BodyPublisher multipart(String boundary, String purpose, ChatFileType type, byte[] data) {
        String part = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"";
        String header = part + "purpose\"\r\n\r\n" + purpose + "\r\n"
                + part + "expires_after[anchor]\"\r\n\r\ncreated_at\r\n"
                + part + "expires_after[seconds]\"\r\n\r\n3600\r\n"
                + part + "file\"; filename=\"attachment." + type.extension() + "\"\r\n"
                + "Content-Type: " + type.mime() + "\r\n\r\n";
        return BodyPublishers.concat(BodyPublishers.ofString(header), BodyPublishers.ofByteArray(data),
                BodyPublishers.ofString("\r\n--" + boundary + "--\r\n"));
    }

    private String send(HttpRequest request) throws IOException, InterruptedException {
        var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var body = response.body()) {
            switch (response.statusCode()) {
                case 200, 201 -> { }
                case 400, 413, 422 -> throw new ChatFailure(ChatError.UNSUPPORTED_FILE);
                case 408, 504 -> throw new ChatFailure(ChatError.DOCUMENT_TIMEOUT);
                case 429 -> throw new ChatFailure(ChatError.TOO_MANY_REQUESTS);
                default -> throw new ChatFailure(ChatError.MODEL_ERROR);
            }
            byte[] bytes = body.readNBytes(MAX_METADATA_BYTES + 1);
            if (bytes.length > MAX_METADATA_BYTES) throw new ChatFailure(ChatError.MODEL_ERROR);
            String id = json.readTree(bytes).path("id").asString("");
            if (!id.matches("file-[A-Za-z0-9_-]{1,200}")) throw new ChatFailure(ChatError.MODEL_ERROR);
            return id;
        }
    }
}
