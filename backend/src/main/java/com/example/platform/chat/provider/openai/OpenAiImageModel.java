package com.example.platform.chat.provider.openai;

import com.example.platform.chat.config.ChatCatalog;
import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatInputs;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** One synchronous JSON response. Never follow a provider-supplied image URL or retry a paid request. */
@Component
@Profile(ChatSettings.PROFILE)
public class OpenAiImageModel {
    private static final int RESPONSE_LIMIT = 8 * 1024 * 1024;
    private static final int MAX_BASE64 = (ChatInputs.IMAGE_LIMIT + 2) / 3 * 4;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).version(HttpClient.Version.HTTP_1_1).build();
    private final ObjectMapper json;
    private final Duration reserve;

    public OpenAiImageModel(ObjectMapper json, ChatCatalog catalog) {
        this.json = json;
        // Leave time for both object writes and the final transaction.
        reserve = catalog.storage() == null ? Duration.ZERO : catalog.storage().timeout().multipliedBy(2).plusSeconds(3);
    }

    @PreDestroy
    void close() { http.shutdownNow(); }

    public record Result(byte[] bytes, String requestId, ChatError error) {}

    public Result generate(String runId, ChatCatalog.Target target, String prompt, long deadline, Runnable checkActive)
            throws InterruptedException {
        long until = deadline - reserve.toNanos();
        long remaining = until - System.nanoTime();
        if (remaining <= 0) return new Result(null, null, ChatError.MODEL_TIMEOUT);
        var request = HttpRequest.newBuilder(URI.create(target.url())).timeout(Duration.ofNanos(remaining))
                .header("Content-Type", "application/json").header("Accept", "application/json")
                .header("Idempotency-Key", runId);
        if (!target.apiKey().isBlank()) request.header("Authorization", "Bearer " + target.apiKey());
        var body = Map.of("model", target.model(), "prompt", prompt, "n", 1);
        var post = request.POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))).build();
        var task = new FutureTask<>(() -> fetch(post));
        checkActive.run();
        Thread.ofVirtual().name("chat-image-reader").start(task);
        try {
            // A request timeout alone does not bound reads after the HTTP headers arrive.
            while ((remaining = until - System.nanoTime()) > 0) {
                checkActive.run();
                try {
                    return task.get(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(ChatSettings.BATCH_MILLIS)),
                            TimeUnit.NANOSECONDS);
                } catch (TimeoutException waiting) {
                    // Recheck local cancellation, lease and total time.
                }
            }
            return new Result(null, null, ChatError.MODEL_TIMEOUT);
        } catch (ExecutionException e) {
            return new Result(null, null, ChatError.UNKNOWN_FINISH);
        } finally {
            task.cancel(true);
        }
    }

    private Result fetch(HttpRequest request) throws InterruptedException {
        String id = null;
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            id = response.headers().firstValue("x-request-id").filter(v -> v.length() <= 200).orElse(null);
            try (var input = response.body()) {
                if (response.statusCode() == 429) return new Result(null, id, ChatError.TOO_MANY_REQUESTS);
                if (response.statusCode() == 408 || response.statusCode() == 504) {
                    return new Result(null, id, ChatError.MODEL_TIMEOUT);
                }
                if (response.statusCode() >= 500) return new Result(null, id, ChatError.UNKNOWN_FINISH);
                byte[] bytes = input.readNBytes(RESPONSE_LIMIT + 1);
                if (bytes.length > RESPONSE_LIMIT) return new Result(null, id, ChatError.MODEL_ERROR);
                return decode(bytes, response.statusCode(), id);
            }
        } catch (HttpTimeoutException ex) {
            return new Result(null, id, ChatError.MODEL_TIMEOUT);
        } catch (IOException ex) {
            return new Result(null, id, ChatError.UNKNOWN_FINISH);
        }
    }

    Result decode(byte[] bytes, int status, String id) {
        try {
            var root = json.readTree(bytes);
            if (status != 200 || root.hasNonNull("error")) {
                String code = root.path("error").path("code").asString("");
                boolean refused = "content_policy_violation".equals(code) || "moderation_blocked".equals(code);
                return new Result(null, id, refused ? ChatError.MODEL_REFUSED : ChatError.MODEL_ERROR);
            }
            var data = root.path("data");
            var field = data.path(0).path("b64_json");
            if (data.isArray() && data.size() == 1 && field.isString()) {
                var encoded = field.asString();
                if (!encoded.isEmpty() && encoded.length() <= MAX_BASE64) {
                    byte[] decoded = Base64.getDecoder().decode(encoded);
                    if (decoded.length <= ChatInputs.IMAGE_LIMIT) return new Result(decoded, id, null);
                }
            }
        } catch (tools.jackson.core.JacksonException | IllegalArgumentException ex) {
            // Never log raw response or parser diagnostics containing provider data.
        }
        return new Result(null, id, ChatError.MODEL_ERROR);
    }
}
