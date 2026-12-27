package com.example.platform.chat.provider.openai;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatFileType;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Input;
import com.example.platform.chat.domain.ChatState.Usage;
import com.example.platform.chat.provider.ChatModel;
import com.example.platform.chat.provider.deepseek.DeepSeekProtocol;
import com.example.platform.chat.service.model.ChatModels;
import com.example.platform.chat.service.model.ChatPrompt;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.net.ProtocolException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@Profile(ChatSettings.PROFILE)
public class OpenAiChatModel implements ChatModel {
    private static final int MAX_FRAME_CHARS = 65_536;
    private static final int MODEL_QUEUE = 32;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).version(HttpClient.Version.HTTP_1_1).build();
    private final ChatSettings settings;
    private final ObjectMapper json;
    private final MeterRegistry metrics;
    private final DeepSeekProtocol deepSeek;

    public OpenAiChatModel(ChatSettings settings, ObjectMapper json, DeepSeekProtocol deepSeek,
                           MeterRegistry metrics) {
        this.metrics = metrics;
        this.deepSeek = deepSeek;
        this.settings = settings;
        this.json = json;
    }

    @PreDestroy
    void shutdown() { http.shutdownNow(); }

    @Override
    public Call open(String runId, ChatPrompt input, ChatModels.Resolved resolved, long deadline,
                     Runnable beforeSend, Runnable checkActive) throws InterruptedException {
        // Leave one idle window for the answer, capped at half the round for short deployments.
        long reserve = Math.min(settings.modelIdle().toNanos(), settings.generationTimeout().toNanos() / 2);
        var uploads = deepSeek.openBatch(resolved, deadline - reserve, beforeSend, checkActive);
        try {
            var messages = input.messages(content(input, resolved.choice().supportsMultimodal(), uploads, checkActive));
            beforeSend.run();
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) throw new ChatFailure(ChatError.MODEL_TIMEOUT);
            var body = requestBody(resolved, messages, resolved.target().limits(settings).maxOutputTokens(), false);
            return new Upstream(request(runId, resolved, Duration.ofNanos(remaining), body), uploads,
                    resolved.selection().modelId());
        } catch (InterruptedException | RuntimeException ex) {
            uploads.close();
            throw ex;
        }
    }

    @Override
    public Call summarize(String jobId, List<Input> messages, ChatModels.Resolved model, Duration timeout, int maxTokens) {
        var body = requestBody(model, messages, maxTokens, true);
        return new Upstream(request(jobId, model, timeout, body), null, model.selection().modelId());
    }

    private Object content(ChatPrompt input, boolean images, DeepSeekProtocol.Batch uploads,
                           Runnable checkActive) throws InterruptedException {
        if (input.attachments().isEmpty()) return input.question();
        var parts = new ArrayList<Map<String, Object>>();
        parts.add(Map.of("type", "text", "text", input.question()));
        for (var file : input.attachments()) {
            checkActive.run();
            var type = ChatFileType.of(file.fileName());
            byte[] data = input.read(file);
            switch (type.kind()) {
                case IMAGE -> {
                    String mime = type == ChatFileType.JPEG ? "image/jpeg" : "image/png";
                    String url = "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(data);
                    parts.add(Map.of("type", "image_url", "image_url", Map.of("url", url)));
                }
                case TEXT -> parts.add(Map.of("type", "text", "text", "附件内容：\n" + new String(data, StandardCharsets.UTF_8)));
                case DOCUMENT -> parts.add(Map.of("type", "file", "file_id", uploads.upload(type, data, images)));
            }
        }
        return parts;
    }

    private HttpRequest request(String runId, ChatModels.Resolved resolved, Duration timeout, Map<String, Object> body) {
        var target = resolved.target();
        var request = HttpRequest.newBuilder(URI.create(target.url()))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .header("Idempotency-Key", runId);
        if (!target.apiKey().isBlank()) {
            request.header("Authorization", "Bearer " + target.apiKey());
        }
        return request.POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))).build();
    }

    static Map<String, Object> requestBody(ChatModels.Resolved resolved, List<Input> input, Integer maxOutput,
                                           boolean summary) {
        var target = resolved.target();
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("model", target.model());
        body.put("messages", input);
        body.put("stream", true);
        if (maxOutput != null) {
            body.put(target.completionTokens() ? "max_completion_tokens" : "max_tokens", maxOutput);
        }
        if (resolved.selection().effort() != null) {
            body.put("reasoning_effort", resolved.selection().effort());
        }
        if (summary) DeepSeekProtocol.configureSummary(target, body);
        return body;
    }

    private final class Upstream implements Call {
        private final ArrayBlockingQueue<Event> events = new ArrayBlockingQueue<>(MODEL_QUEUE);
        private final Thread reader;
        private final DeepSeekProtocol.Batch uploads;
        private final String modelId;
        private final String operation;
        private volatile InputStream stream;
        private volatile boolean closed;
        private String outcome = "CLOSED";
        private Integer totalTokens;
        private Integer promptTokens;
        private Integer completionTokens;
        private Integer reasoningTokens;

        Upstream(HttpRequest request, DeepSeekProtocol.Batch uploads, String modelId) {
            this.modelId = modelId;
            this.uploads = uploads;
            operation = uploads == null ? "summary" : "answer";
            reader = Thread.ofVirtual().name("chat-model-reader").unstarted(() -> fetch(request));
            reader.start();
        }

        @Override
        public Event next(Duration wait) throws InterruptedException {
            return events.poll(wait.toMillis(), TimeUnit.MILLISECONDS);
        }

        @Override
        public void close() {
            closed = true;
            reader.interrupt();
            closeStream(stream);
            if (uploads != null) uploads.close();
        }

        private void fetch(HttpRequest request) {
            long started = System.nanoTime();
            String providerId = null;
            try {
                var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
                stream = response.body();
                providerId = response.headers().firstValue("x-request-id").filter(s -> s.length() <= 200).orElse(null);
                if (!closed) {
                    int status = response.statusCode();
                    if (status >= 200 && status < 300) {
                        var type = response.headers().firstValue("Content-Type").orElse("");
                        if (type.toLowerCase(java.util.Locale.ROOT).startsWith("text/event-stream")) {
                            parse(providerId);
                        } else {
                            failed(ChatError.STREAM_BROKEN, providerId);
                        }
                    } else if (status == 400 && contextLimit(readError(stream))) {
                        failed(ChatError.CONTEXT_LIMIT, providerId);
                    } else if (status == 429) {
                        failed(ChatError.TOO_MANY_REQUESTS, providerId);
                    } else if (status == 408 || status == 504) {
                        failed(ChatError.MODEL_TIMEOUT, providerId);
                    } else if (status >= 400 && status < 500) {
                        finish(new End(ChatRunStatus.FAILED, ChatError.MODEL_ERROR, usage(), providerId));
                    } else {
                        failed(ChatError.UNKNOWN_FINISH, providerId);
                    }
                }
            } catch (HttpTimeoutException ex) {
                offerEnd(ChatError.MODEL_TIMEOUT, providerId);
            } catch (IOException | RuntimeException ex) {
                offerEnd(ChatError.STREAM_BROKEN, providerId);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                closeStream(stream);
                metrics.timer("chat.model.duration", "model", modelId, "operation", operation, "outcome", outcome)
                        .record(System.nanoTime() - started, TimeUnit.NANOSECONDS);
                // Usage frames can be cumulative. Record only the last reported counts per call.
                metrics.counter("chat.model.requests", "model", modelId, "operation", operation, "usage", totalTokens == null ? "missing" : "known",
                        "request.id", providerId == null ? "missing" : "known").increment();
                recordTokens("input", promptTokens);
                recordTokens("output", completionTokens);
                recordTokens("total", totalTokens);
            }
        }

        private void recordTokens(String kind, Integer value) {
            if (value != null) metrics.counter("chat.model.tokens", "model", modelId, "operation", operation, "kind", kind).increment(value);
        }

        private Usage usage() {
            return new Usage(promptTokens, completionTokens, totalTokens);
        }

        private void parse(String providerId) throws IOException, InterruptedException {
            String finish = null;
            try (var input = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8.newDecoder()))) {
                while (!closed) {
                    String data;
                    try {
                        data = readFrame(input);
                    } catch (IOException ex) {
                        // Only a lost connection while waiting for trailing usage can stand in for EOF.
                        if (finish == null || ex instanceof CharacterCodingException || ex instanceof ProtocolException
                                || ex instanceof HttpTimeoutException || ex instanceof InterruptedIOException
                                || Thread.currentThread().isInterrupted()) throw ex;
                        break;
                    }
                    if (data == null || "[DONE]".equals(data)) break;
                    JsonNode frame = json.readTree(data);
                    if (frame.hasNonNull("usage")) {
                        var usage = frame.path("usage");
                        totalTokens = tokens(usage.path("total_tokens"), totalTokens);
                        promptTokens = tokens(usage.path("prompt_tokens"), promptTokens);
                        completionTokens = tokens(usage.path("completion_tokens"), completionTokens);
                        reasoningTokens = tokens(usage.path("completion_tokens_details").path("reasoning_tokens"),
                                reasoningTokens);
                    }
                    if (frame.hasNonNull("error")) {
                        if (contextLimit(frame)) {
                            failed(ChatError.CONTEXT_LIMIT, providerId);
                        } else {
                            finish(new End(ChatRunStatus.FAILED, ChatError.MODEL_ERROR, usage(), providerId));
                        }
                        return;
                    }
                    JsonNode choice = frame.path("choices").path(0);
                    if (!choice.path("delta").path("refusal").asString("").isBlank()) {
                        finish(new End(ChatRunStatus.FAILED, ChatError.MODEL_REFUSED, usage(), providerId));
                        return;
                    }
                    String text = choice.path("delta").path("content").asString("");
                    if (!text.isEmpty() && finish == null) {
                        events.put(new Delta(text));
                    } else if (finish == null && !choice.path("delta").path("reasoning_content").asString("").isBlank()) {
                        events.put(Activity.REASONING);
                    }
                    if (choice.hasNonNull("finish_reason")) {
                        finish = choice.path("finish_reason").asString();
                    }
                }
            }
            if (!closed) finish(result(finish, usage(), providerId, reasoningTokens));
        }

        private void finish(End end) throws InterruptedException {
            events.put(end);
            outcome = end.status().code();
        }

        private void offerEnd(ChatError error, String providerId) {
            if (!closed) {
                try {
                    failed(error, providerId);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        private void failed(ChatError error, String providerId) throws InterruptedException {
            finish(new End(ChatRunStatus.INTERRUPTED, error, usage(), providerId));
        }
    }

    private JsonNode readError(InputStream input) throws IOException {
        try {
            return json.readTree(input.readNBytes(MAX_FRAME_CHARS));
        } catch (RuntimeException ex) {
            return json.nullNode();
        }
    }

    private static boolean contextLimit(JsonNode data) {
        String code = data.path("error").path("code").asString("");
        return "context_length_exceeded".equals(code) || "context_window_exceeded".equals(code);
    }

    private static Integer tokens(JsonNode amount, Integer previous) {
        if (amount.isIntegralNumber() && amount.canConvertToInt() && amount.asInt() >= 0) return amount.asInt();
        return previous;
    }

    static End result(String signal, Usage usage, String providerId, Integer reasoningTokens) {
        return switch (signal == null ? "" : signal) {
            case "stop", "end_turn" -> new End(ChatRunStatus.COMPLETED, null, usage, providerId, reasoningTokens);
            case "length", "max_tokens" -> new End(ChatRunStatus.INTERRUPTED, ChatError.OUTPUT_LIMIT, usage, providerId, reasoningTokens);
            case "context_length_exceeded" -> new End(ChatRunStatus.INTERRUPTED, ChatError.CONTEXT_LIMIT, usage, providerId, reasoningTokens);
            case "content_filter", "refusal" -> new End(ChatRunStatus.FAILED, ChatError.MODEL_REFUSED, usage, providerId, reasoningTokens);
            case "" -> new End(ChatRunStatus.INTERRUPTED, ChatError.STREAM_BROKEN, usage, providerId, reasoningTokens);
            default -> new End(ChatRunStatus.INTERRUPTED, ChatError.UNKNOWN_FINISH, usage, providerId, reasoningTokens);
        };
    }

    static String readFrame(BufferedReader input) throws IOException {
        var data = new StringBuilder();
        var line = new StringBuilder();
        for (int ch; (ch = input.read()) != -1; ) {
            if (ch == '\r' || ch == '\n') {
                // A blank CR already completes the frame. An optional LF is harmless on the next read.
                if (line.isEmpty() && !data.isEmpty()) {
                    return data.substring(0, data.length() - 1);
                }
                if (ch == '\r') {
                    input.mark(1);
                    if (input.read() != '\n') {
                        input.reset();
                    }
                }
                if (line.indexOf("data:") == 0) {
                    int start = line.length() > 5 && line.charAt(5) == ' ' ? 6 : 5;
                    data.append(line, start, line.length()).append('\n');
                }
                line.setLength(0);
            } else {
                line.append((char) ch);
            }
            if (line.length() + data.length() > MAX_FRAME_CHARS) {
                throw new ProtocolException("Model frame exceeded the configured safety bound");
            }
        }
        return null;
    }

    private static void closeStream(InputStream stream) {
        if (stream != null) {
            try {
                stream.close();
            } catch (IOException ignored) {
                // Closing is a best-effort cancellation of the upstream transport.
            }
        }
    }
}
