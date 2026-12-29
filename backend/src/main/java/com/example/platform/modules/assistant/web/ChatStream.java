package com.example.platform.modules.assistant.web;

import com.example.platform.modules.assistant.service.ChatService.Event;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.Disposables;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

final class ChatStream {
    private static final Logger log = LoggerFactory.getLogger(ChatStream.class);
    private final SseEmitter emitter = new SseEmitter(0L);
    private final long start = System.nanoTime();
    private String outcome = "interrupted";
    private long firstContent = -1;

    private ChatStream() {}

    static SseEmitter send(Flux<Event> events, String traceId) {
        return new ChatStream().connect(events, traceId);
    }

    private SseEmitter connect(Flux<Event> events, String traceId) {
        var connection = Disposables.swap();
        emitter.onCompletion(connection::dispose);
        emitter.onTimeout(connection::dispose);
        emitter.onError(error -> connection.dispose());
        var heartbeat = Flux.interval(Duration.ofSeconds(5)).map(t -> new Event("heartbeat", t));
        var output = events.onErrorResume(failure -> {
            log.warn("Assistant failed traceId={} type={}", traceId, failure.getClass().getName());
            var error = failure instanceof TimeoutException
                    ? Map.of("code", "ASSISTANT_TIMEOUT", "message", "回复超时，请重新提问")
                    : Map.of("code", "ASSISTANT_FAILED", "message", "本次查询未完成，请重新提问");
            return Flux.just(new Event("error", error));
        }).concatWithValues(new Event("stopped", Map.of()));
        connection.update(Flux.merge(8, output, heartbeat)
                .takeWhile(event -> !event.name().equals("stopped"))
                .publishOn(Schedulers.boundedElastic(), 8)
                .doOnNext(this::write)
                .doFinally(signal -> log.info("Assistant stream ended traceId={} result={} signal={} firstMs={} elapsedMs={}",
                        traceId, outcome, signal, firstContent, elapsed()))
                .subscribe(ignored -> {}, failure -> emitter.complete(), emitter::complete));
        return emitter;
    }

    private void write(Event event) {
        try {
            emitter.send(event.name().equals("heartbeat") ? SseEmitter.event().comment("keepalive")
                    : SseEmitter.event().name(event.name()).data(event.payload()));
            if (firstContent < 0 && event.name().equals("ui.delta")) {
                firstContent = elapsed();
            }
            if (event.name().equals("done") || event.name().equals("error")) {
                outcome = event.name();
            }
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private long elapsed() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }
}
