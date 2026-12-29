package com.example.platform.modules.assistant.service;

import com.example.platform.common.Actor;
import com.example.platform.common.UseCaseException;
import com.example.platform.modules.assistant.tool.TurnData;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

import static com.example.platform.common.UseCaseException.Reason.BUSY;
import static com.example.platform.common.UseCaseException.Reason.CONFLICT;
import static com.example.platform.common.UseCaseException.Reason.UNAVAILABLE;

@Service
@Profile("procurement")
public class ChatService {
    private static final Logger log = LoggerFactory.getLogger(ChatService.class);
    private static final String HISTORY = "current";

    public record Event(String name, Object payload) {}
    private record Session(Actor actor, UUID id) {}

    private final ChatClient client;
    private final Cache<Session, ChatMemory> memories;
    private final ConcurrentHashMap<Session, Sinks.One<Boolean>> active = new ConcurrentHashMap<>();
    private final Semaphore capacity;
    private final int maxMessages;
    private final Duration timeout;

    public ChatService(ObjectProvider<ChatClient> client, @Value("${procurement.ai.concurrency}") int concurrency,
            @Value("${procurement.ai.memory.sessions}") int sessions, @Value("${procurement.ai.memory.idle}") Duration idle,
            @Value("${procurement.ai.memory.messages}") int maxMessages,
            @Value("${procurement.ai.timeout}") Duration timeout) {
        this.client = client.getIfAvailable();
        this.capacity = new Semaphore(concurrency);
        this.memories = Caffeine.newBuilder().maximumSize(sessions).expireAfterAccess(idle).build();
        this.maxMessages = maxMessages;
        this.timeout = timeout;
    }

    public Flux<Event> chat(Actor actor, UUID conversationId, String message) {
        if (client == null) {
            throw new UseCaseException(UNAVAILABLE, "尚未启用模型，可使用库存和采购单页面");
        }
        var session = new Session(actor, conversationId);
        var stop = Sinks.<Boolean>one();
        if (active.putIfAbsent(session, stop) != null) {
            throw new UseCaseException(CONFLICT, "当前会话正在回复");
        }
        if (!capacity.tryAcquire()) {
            active.remove(session, stop);
            throw new UseCaseException(BUSY, "模型繁忙，请稍后再试");
        }
        String traceId = MDC.get("traceId");
        var history = memories.get(session, key -> MessageWindowChatMemory.builder().maxMessages(maxMessages).build());
        var turn = new TurnData(actor);
        var response = new StringBuilder();
        var request = new UserMessage(message);
        // Save only a complete turn. Clearing a session detaches its window even if an old signal arrives later.
        return Flux.defer(() -> client.prompt().messages(history.get(HISTORY)).messages(request)
                        .toolContext(Map.of("turn", turn)).stream().chatResponse())
                .concatMapIterable(chunk -> events(chunk, turn, response, traceId))
                .concatWith(Mono.fromSupplier(() -> {
                    if (response.isEmpty()) {
                        throw new IllegalStateException("Empty model response");
                    }
                    // References such as r1 expire at the end of this turn.
                    String summary = turn.summary();
                    String remembered = summary.isEmpty() ? response.toString() : "上次查询条件：" + summary;
                    history.add(HISTORY, List.of(request, new AssistantMessage(remembered)));
                    return new Event("done", Map.of());
                }))
                .takeUntilOther(stop.asMono())
                .takeUntilOther(Mono.delay(timeout).flatMap(tick -> Mono.error(new TimeoutException())))
                .doFinally(signal -> {
                    active.remove(session, stop);
                    capacity.release();
                });
    }

    private List<Event> events(ChatResponse chunk, TurnData turn, StringBuilder content, String traceId) {
        List<Event> events = new ArrayList<>();
        for (var data : turn.drain()) {
            events.add(new Event("data", data));
        }
        var usage = chunk.getMetadata().getUsage();
        if (usage.getTotalTokens() != null && usage.getTotalTokens() > 0) {
            log.info("Assistant tokens traceId={} input={} output={}", traceId, usage.getPromptTokens(), usage.getCompletionTokens());
        }
        var result = chunk.getResult();
        String text = result == null ? null : result.getOutput().getText();
        if (text != null && !text.isEmpty()) {
            content.append(text);
            events.add(new Event("ui.delta", Map.of("text", text)));
        }
        return events;
    }

    public void clear(Actor actor, UUID conversationId) {
        memories.invalidate(new Session(actor, conversationId));
        stop(actor, conversationId);
    }

    public void stop(Actor actor, UUID conversationId) {
        var stop = active.get(new Session(actor, conversationId));
        if (stop != null) {
            stop.tryEmitValue(true);
        }
    }
}
