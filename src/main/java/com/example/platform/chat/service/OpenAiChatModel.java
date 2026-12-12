package com.example.platform.chat.service;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Input;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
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

    public OpenAiChatModel(ChatSettings settings, ObjectMapper json) {
        this.settings = settings;
        this.json = json;
    }

    @Override
    public Call open(String runId, List<Input> input, ChatModels.Resolved resolved) {
        var target = resolved.target();
        var request = HttpRequest.newBuilder(URI.create(target.url()))
                .timeout(settings.generationTimeout())
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .header("Idempotency-Key", runId);
        if (!target.apiKey().isBlank()) {
            request.header("Authorization", "Bearer " + target.apiKey());
        }
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("model", target.model());
        body.put("messages", input);
        body.put("stream", true);
        body.put(target.completionTokens() ? "max_completion_tokens" : "max_tokens", settings.maxOutputTokens());
        if (resolved.selection().effort() != null) body.put("reasoning_effort", resolved.selection().effort());
        return new Upstream(request.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build());
    }

    private final class Upstream implements Call {
        private final ArrayBlockingQueue<Event> events = new ArrayBlockingQueue<>(MODEL_QUEUE);
        private final Thread reader;
        private volatile InputStream stream;
        private volatile boolean closed;

        Upstream(HttpRequest request) {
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
        }

        private void fetch(HttpRequest request) {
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
                    } else if (status >= 400 && status < 500) {
                        events.put(new End(ChatRunStatus.FAILED, ChatError.MODEL_ERROR, null, providerId));
                    } else {
                        failed(ChatError.UNKNOWN_FINISH, providerId);
                    }
                }
            } catch (java.net.http.HttpTimeoutException ex) {
                offerEnd(ChatError.MODEL_TIMEOUT, providerId);
            } catch (IOException | RuntimeException ex) {
                offerEnd(ChatError.STREAM_BROKEN, providerId);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                closeStream(stream);
            }
        }

        private void parse(String providerId) throws IOException, InterruptedException {
            String finish = null;
            Integer usage = null;
            try (var input = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8.newDecoder()))) {
                String data;
                while (!closed && (data = readFrame(input)) != null && !"[DONE]".equals(data)) {
                    JsonNode frame = json.readTree(data);
                    if (frame.hasNonNull("error")) {
                        if (contextLimit(frame)) {
                            failed(ChatError.CONTEXT_LIMIT, providerId);
                        } else {
                            events.put(new End(ChatRunStatus.FAILED, ChatError.MODEL_ERROR, null, providerId));
                        }
                        return;
                    }
                    JsonNode amount = frame.path("usage").path("total_tokens");
                    if (amount.isIntegralNumber() && amount.asInt() >= 0) {
                        usage = amount.asInt();
                    }
                    JsonNode choice = frame.path("choices").path(0);
                    if (!choice.path("delta").path("refusal").asText("").isBlank()) {
                        events.put(new End(ChatRunStatus.FAILED, ChatError.MODEL_REFUSED, usage, providerId));
                        return;
                    }
                    String text = choice.path("delta").path("content").asText("");
                    if (!text.isEmpty() && finish == null) {
                        events.put(new Delta(text));
                    } else if (finish == null && !choice.path("delta").path("reasoning_content").asText("").isBlank()) {
                        events.put(Activity.REASONING);
                    }
                    if (choice.hasNonNull("finish_reason")) {
                        finish = choice.path("finish_reason").asText();
                    }
                }
            }
            if (!closed) {
                events.put(result(finish, usage, providerId));
            }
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
            events.put(new End(ChatRunStatus.INTERRUPTED, error, null, providerId));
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
        String code = data.path("error").path("code").asText("");
        return "context_length_exceeded".equals(code) || "context_window_exceeded".equals(code);
    }

    static End result(String signal, Integer usage, String providerId) {
        return switch (signal == null ? "" : signal) {
            case "stop", "end_turn" -> new End(ChatRunStatus.COMPLETED, null, usage, providerId);
            case "length", "max_tokens" -> new End(ChatRunStatus.INTERRUPTED, ChatError.OUTPUT_LIMIT, usage, providerId);
            case "context_length_exceeded" -> new End(ChatRunStatus.INTERRUPTED, ChatError.CONTEXT_LIMIT, usage, providerId);
            case "content_filter", "refusal" -> new End(ChatRunStatus.FAILED, ChatError.MODEL_REFUSED, usage, providerId);
            case "" -> new End(ChatRunStatus.INTERRUPTED, ChatError.STREAM_BROKEN, usage, providerId);
            default -> new End(ChatRunStatus.INTERRUPTED, ChatError.UNKNOWN_FINISH, usage, providerId);
        };
    }

    static String readFrame(BufferedReader input) throws IOException {
        var data = new StringBuilder();
        var line = new StringBuilder();
        for (int ch; (ch = input.read()) != -1; ) {
            if (ch == '\r' || ch == '\n') {
                if (ch == '\r') {
                    input.mark(1);
                    if (input.read() != '\n') {
                        input.reset();
                    }
                }
                if (line.isEmpty() && !data.isEmpty()) {
                    return data.substring(0, data.length() - 1);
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
                throw new IOException("Model frame exceeded the configured safety bound");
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
