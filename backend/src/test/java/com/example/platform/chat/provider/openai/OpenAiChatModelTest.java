package com.example.platform.chat.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.platform.chat.config.ChatCatalog;
import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatInputs.Stored;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Usage;
import com.example.platform.chat.mapper.ChatInputMapper;
import com.example.platform.chat.provider.ChatModel;
import com.example.platform.chat.provider.deepseek.DeepSeekProtocol;
import com.example.platform.chat.service.file.ChatFiles;
import com.example.platform.chat.service.model.ChatModels;
import com.example.platform.chat.service.model.ChatPrompt;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class OpenAiChatModelTest {
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final JsonMapper json = JsonMapper.builder().build();
    private final DeepSeekProtocol uploads = new DeepSeekProtocol(json, metrics);
    private final ChatFiles files = mock(ChatFiles.class);
    private final ChatSettings settings = mock(ChatSettings.class);
    private final OpenAiChatModel model = new OpenAiChatModel(settings, json, uploads, metrics);
    private HttpServer http;
    private ChatModels.Resolved selected;

    @BeforeEach
    void setUp() throws Exception {
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.start();
        when(settings.modelUrl()).thenReturn("http://127.0.0.1:" + http.getAddress().getPort() + "/v1/chat/completions");
        when(settings.model()).thenReturn("test-model");
        when(settings.apiKey()).thenReturn("test-only");
        when(settings.modelTextFiles()).thenReturn(true);
        when(settings.modelDeepseekFiles()).thenReturn(true);
        when(settings.contextTokens()).thenReturn(16_384);
        when(settings.maxOutputTokens()).thenReturn(2_048);
        when(settings.systemPrompt()).thenReturn("");
        when(settings.generationTimeout()).thenReturn(Duration.ofSeconds(120));
        when(settings.modelIdle()).thenReturn(Duration.ofSeconds(30));
        var catalog = new ChatCatalog(null, null, false, mock(ChatCatalog.Storage.class));
        selected = new ChatModels(mock(ChatInputMapper.class), catalog, settings).resolve(null, null, null);
    }

    @AfterEach
    void tearDown() {
        model.shutdown();
        uploads.shutdown();
        http.stop(0);
        metrics.close();
    }

    @Test
    void onlyOfficialDeepSeekSummariesDisableThinking() {
        var catalog = new ChatCatalog(null, null, false, null);
        when(settings.model()).thenReturn("deepseek-flash");
        var compatible = new ChatModels(mock(ChatInputMapper.class), catalog, settings).currentText("default");
        assertThat(OpenAiChatModel.requestBody(compatible, List.of(), 256, true)).doesNotContainKey("thinking");

        when(settings.modelUrl()).thenReturn("https://api.deepseek.com/chat/completions");
        for (String name : List.of("deepseek-flash", "deepseek-v4-pro")) {
            when(settings.model()).thenReturn(name);
            var official = new ChatModels(mock(ChatInputMapper.class), catalog, settings).currentText("default");
            assertThat(OpenAiChatModel.requestBody(official, List.of(), 256, true))
                    .containsEntry("thinking", Map.of("type", "disabled")).containsEntry("max_tokens", 256)
                    .doesNotContainKey("reasoning_effort");
            assertThat(OpenAiChatModel.requestBody(official, List.of(), null, false))
                    .doesNotContainKeys("thinking", "max_tokens");
        }
    }

    @Test
    void cumulativeUsageIsCountedOnceAndPrivateValuesAreNotMetricTags() throws Exception {
        http.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
                exchange.getResponseHeaders().add("x-request-id", "private-request-id");
                byte[] body = """
                        data: {"choices":[{"delta":{"content":"ok"},"finish_reason":"stop"}],"usage":{"total_tokens":2}}

                        data: {"choices":[],"usage":{"prompt_tokens":5,"completion_tokens":3,"total_tokens":8,"completion_tokens_details":{"reasoning_tokens":2}}}

                        data: [DONE]

                        """.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        var input = new ChatPrompt(List.of(), "private-question", List.of(), "", Long.MAX_VALUE, files::read);
        try (var call = model.open("private-run", input, selected, System.nanoTime() + Duration.ofSeconds(60).toNanos(),
                () -> {}, () -> {})) {
            assertThat(call.next(Duration.ofSeconds(5))).isEqualTo(new ChatModel.Delta("ok"));
            assertThat(call.interrupted(ChatError.OUTPUT_LIMIT).providerId()).isEqualTo("private-request-id");
            assertThat(call.next(Duration.ofSeconds(5))).isInstanceOfSatisfying(ChatModel.End.class,
                    end -> {
                        assertThat(end.usage()).isEqualTo(new Usage(5, 3, 8));
                        assertThat(call.interrupted(ChatError.OUTPUT_LIMIT).usage()).isEqualTo(end.usage());
                        assertThat(end.reasoningTokens()).isEqualTo(2);
                    });
        }
        org.awaitility.Awaitility.await().untilAsserted(() ->
                assertThat(metrics.get("chat.model.tokens").tag("kind", "total").counter().count()).isEqualTo(8));
        assertThat(metrics.get("chat.model.duration").tags("model", "default", "outcome", "COMPLETED")
                .timer().count()).isOne();
        assertThat(metrics.get("chat.model.tokens").tag("kind", "input").counter().count()).isEqualTo(5);
        assertThat(metrics.get("chat.model.tokens").tag("kind", "output").counter().count()).isEqualTo(3);
        assertThat(metrics.getMeters()).allSatisfy(m -> assertThat(m.getId().toString()).doesNotContain("private-", "test-only"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"stop", "end_turn", "length", "max_tokens"})
    void lostTransportAfterFinishKeepsTheLastCompleteFrame(String reason) throws Exception {
        var end = responseWithTail(reason, "data: {\"usage\":", true);
        boolean limited = reason.equals("length") || reason.equals("max_tokens");
        assertThat(end.status()).isEqualTo(limited ? ChatRunStatus.INTERRUPTED : ChatRunStatus.COMPLETED);
        assertThat(end.error()).isEqualTo(limited ? ChatError.OUTPUT_LIMIT : null);
        assertThat(end.usage()).isEqualTo(new Usage(null, 3, null));
        assertThat(end.reasoningTokens()).isEqualTo(1);
    }

    @Test
    void lostTransportNeedsACompleteFinishFrame() throws Exception {
        assertThat(responseWithTail(null, "data: {\"choices\":[{\"finish_reason\":\"stop\"}]}\n", true).error())
                .isEqualTo(ChatError.STREAM_BROKEN);
    }

    @Test
    void explicitErrorAfterFinishStillWins() throws Exception {
        var end = responseWithTail("stop", "data: {\"error\":{\"code\":\"bad\"}}\n\n", false);
        assertThat(end.error()).isEqualTo(ChatError.MODEL_ERROR);
    }

    @Test
    void refusalAfterFinishStillWins() throws Exception {
        var tail = "data: {\"choices\":[{\"delta\":{\"refusal\":\"refused\"}}]}\n\n";
        assertThat(responseWithTail("stop", tail, false).error()).isEqualTo(ChatError.MODEL_REFUSED);
    }

    @Test
    void invalidJsonAfterFinishIsNotALostConnection() throws Exception {
        assertThat(responseWithTail("stop", "data: {\n\n", false).error()).isEqualTo(ChatError.STREAM_BROKEN);
    }

    @Test
    void oversizedFrameAfterFinishIsNotALostConnection() throws Exception {
        String oversized = "data: {\"padding\":\"" + "a".repeat(65_536) + "\"}\n\n";
        assertThat(responseWithTail("stop", oversized, false).error()).isEqualTo(ChatError.STREAM_BROKEN);
    }

    private ChatModel.End responseWithTail(String reason, String tail, boolean disconnect) throws Exception {
        var received = new CountDownLatch(1);
        http.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
                byte[] body = ("""
                        data: {"choices":[{"delta":{"content":"ok"},"finish_reason":%s}],"usage":{"completion_tokens":3,"completion_tokens_details":{"reasoning_tokens":1}}}

                        """.formatted(json.writeValueAsString(reason)) + tail).getBytes(StandardCharsets.UTF_8);
                // Close one byte short after the client has received the first event.
                exchange.sendResponseHeaders(200, disconnect ? body.length + 1 : body.length);
                exchange.getResponseBody().write(body);
                exchange.getResponseBody().flush();
                if (disconnect) received.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        var input = new ChatPrompt(List.of(), "question", List.of(), "", Long.MAX_VALUE, files::read);
        try (var call = model.open("run", input, selected, System.nanoTime() + Duration.ofSeconds(60).toNanos(),
                () -> {}, () -> {})) {
            assertThat(call.next(Duration.ofSeconds(5))).isEqualTo(new ChatModel.Delta("ok"));
            if (disconnect) {
                assertThat(call.interrupted(ChatError.MODEL_TIMEOUT)).isEqualTo(new ChatModel.End(
                        ChatRunStatus.INTERRUPTED, ChatError.MODEL_TIMEOUT, new Usage(null, 3, null), null));
            }
            received.countDown();
            var result = call.next(Duration.ofSeconds(5));
            assertThat(result).isInstanceOf(ChatModel.End.class);
            return (ChatModel.End) result;
        }
    }

    @Test
    void errorFramesKeepReportedUsageWithoutInferringMissingCounts() throws Exception {
        http.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
                byte[] body = """
                        data: {"error":{"code":"bad"},"usage":{"prompt_tokens":5,"completion_tokens":-1}}

                        """.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        var input = new ChatPrompt(List.of(), "question", List.of(), "", Long.MAX_VALUE, files::read);
        try (var call = model.open("run", input, selected, System.nanoTime() + Duration.ofSeconds(60).toNanos(),
                () -> {}, () -> {})) {
            assertThat(call.next(Duration.ofSeconds(5))).isInstanceOfSatisfying(ChatModel.End.class,
                    end -> assertThat(end.usage()).isEqualTo(new Usage(5, null, null)));
        }
        org.awaitility.Awaitility.await().untilAsserted(() ->
                assertThat(metrics.get("chat.model.duration").tags("model", "default", "outcome", "FAILED")
                        .timer().count()).isOne());
    }

    @Test
    void noUploadDuringAnswerReserveAndCancellationReleasesKnownFile() throws Exception {
        var deleted = new CountDownLatch(1);
        var attempts = new AtomicInteger();
        http.createContext("/v1/files", exchange -> {
            try (exchange) {
                if (exchange.getRequestMethod().equals("DELETE") && exchange.getRequestURI().getPath().endsWith("/file-test")) {
                    exchange.sendResponseHeaders(204, -1);
                    deleted.countDown();
                    return;
                }
                attempts.incrementAndGet();
                exchange.getRequestBody().readAllBytes();
                byte[] bytes = "{\"id\":\"file-test\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        var pdf = new Stored("id", "owner", "session", "key", "one.pdf", "application/pdf", 1, "READY", null);
        when(files.read(pdf)).thenReturn(new byte[] {1});
        var input = new ChatPrompt(List.of(), "question", List.of(pdf), "", Long.MAX_VALUE, files::read);
        assertThatThrownBy(() -> model.open("r", input, selected, System.nanoTime() + Duration.ofSeconds(15).toNanos(),
                () -> {}, () -> {})).isInstanceOf(ChatFailure.class).hasMessage("DOCUMENT_TIMEOUT");
        assertThat(attempts.get()).isZero();
        var calls = new AtomicInteger();
        assertThatThrownBy(() -> model.open("r", input, selected, System.nanoTime() + Duration.ofSeconds(60).toNanos(),
                () -> { if (calls.incrementAndGet() == 2) throw new java.util.concurrent.CancellationException(); },
                () -> {})).isInstanceOf(java.util.concurrent.CancellationException.class);
        assertThat(deleted.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(attempts.get()).isOne();
        assertThat(metrics.get("chat.document.upload").tag("purpose", "text_recognition").timer().count()).isOne();
    }
}
