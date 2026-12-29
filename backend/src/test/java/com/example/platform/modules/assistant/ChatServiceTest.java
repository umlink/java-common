package com.example.platform.modules.assistant;

import com.example.platform.common.Actor;
import com.example.platform.common.PageResult;
import com.example.platform.common.UseCaseException;
import com.example.platform.modules.assistant.service.ChatService;
import com.example.platform.modules.assistant.tool.QueryTools;
import com.example.platform.modules.assistant.tool.TurnData;
import com.example.platform.modules.inventory.api.InventoryQuery;
import com.example.platform.modules.purchase.api.PurchaseQuery;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import reactor.core.publisher.Flux;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChatServiceTest {
    private final Actor buyer = new Actor("issuer", "buyer");
    private final UUID id = UUID.randomUUID();
    private final ChatModel model = mock(ChatModel.class);

    private ChatService service() {
        return service(Duration.ofSeconds(5));
    }

    private ChatService service(Duration timeout) {
        when(model.getOptions()).thenReturn(OpenAiChatOptions.builder().model("fixture").build());
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("client", ChatClient.create(model));
        return new ChatService(beans.getBeanProvider(ChatClient.class), 1, 4, Duration.ofMinutes(2),
                20, timeout);
    }

    @Test
    void onlyCompletedTurnsEnterMemoryAndSubjectsAreIsolated() {
        var requests = new CopyOnWriteArrayList<Prompt>();
        when(model.stream(any(Prompt.class))).thenAnswer(call -> {
            requests.add(call.getArgument(0));
            return Flux.just(new ChatResponse(List.of(new Generation(new AssistantMessage("answer")))));
        });
        var chat = service();
        assertThat(chat.chat(buyer, id, "first").map(ChatService.Event::name).collectList()
                .block(Duration.ofSeconds(6))).containsExactly("ui.delta", "done");
        chat.chat(buyer, id, "second").blockLast(Duration.ofSeconds(6));
        chat.chat(new Actor("issuer", "other"), id, "third").blockLast(Duration.ofSeconds(6));
        chat.clear(buyer, id);
        chat.chat(buyer, id, "after clear").blockLast(Duration.ofSeconds(6));
        assertThat(requests).extracting(p -> p.getInstructions().size()).containsExactly(1, 3, 1, 1);
    }

    @Test
    void referencesCarryOnlyCurrentResultsAndKeepTheAuthenticatedActor() {
        var stock = mock(InventoryQuery.class);
        var orders = mock(PurchaseQuery.class);
        var query = new QueryTools(stock, orders);
        var criteria = new QueryTools.Criteria(null, "电脑配件", null, false, true);
        var overview = new InventoryQuery.Overview(1, 0, 1, 0, Map.of("电脑配件", 1L));
        when(stock.overview(any())).thenReturn(overview);
        var page = new PageResult<PurchaseQuery.Summary>(1, 20, List.of(), 0);
        when(orders.search(buyer, new PurchaseQuery.Filter(null, null, "PENDING", null), 1, 20)).thenReturn(page);
        when(model.stream(any(Prompt.class))).thenAnswer(call -> {
            var options = (ToolCallingChatOptions) call.getArgument(0, Prompt.class).getOptions();
            var tools = new ToolContext(options.getToolContext());
            query.getInventoryOverview(criteria, tools);
            query.searchPurchaseOrders(null, null, "PENDING", null, 1, tools);
            return Flux.just(new ChatResponse(List.of(new Generation(new AssistantMessage("answer")))));
        });
        var events = service().chat(buyer, id, "overview").collectList().block(Duration.ofSeconds(6));
        assertThat(events).extracting(ChatService.Event::name).containsExactly("data", "data", "ui.delta", "done");
        assertThat(events.getFirst().payload()).isEqualTo(new TurnData.Data("r1", "overview", criteria, overview));
        assertThat(((TurnData.Data) events.get(1).payload()).value()).isEqualTo(page);
    }

    @Test
    void failedAndTimedOutResponsesLeaveNoHistoryOrBusySlot() {
        var requests = new CopyOnWriteArrayList<Prompt>();
        when(model.stream(any(Prompt.class))).thenAnswer(call -> {
            requests.add(call.getArgument(0));
            return switch (requests.size()) {
                case 1 -> Flux.error(new IllegalStateException("tool unavailable"));
                case 2 -> Flux.never();
                default -> Flux.just(new ChatResponse(List.of(new Generation(new AssistantMessage("ok")))));
            };
        });
        var chat = service(Duration.ofMillis(500));
        assertThatThrownBy(() -> chat.chat(buyer, id, "fail").blockLast(Duration.ofSeconds(3)))
                .hasMessageContaining("tool unavailable");
        assertThatThrownBy(() -> chat.chat(buyer, id, "slow").blockLast(Duration.ofSeconds(3)))
                .hasRootCauseInstanceOf(TimeoutException.class);
        assertThat(chat.chat(buyer, id, "recover").blockLast(Duration.ofSeconds(3)).name()).isEqualTo("done");
        assertThat(requests).extracting(p -> p.getInstructions().size()).containsExactly(1, 1, 1);
    }

    @Test
    void cancellationAndClearReturnTheCapacitySlot() throws Exception {
        var subscribed = new CountDownLatch(1);
        var stopped = new AtomicBoolean();
        when(model.stream(any(Prompt.class))).thenReturn(Flux.<ChatResponse>never()
                .doOnSubscribe(subscription -> subscribed.countDown())
                .doOnCancel(() -> stopped.set(true)));
        var chat = service();
        var first = chat.chat(buyer, id, "one").subscribe();
        assertThat(subscribed.await(3, TimeUnit.SECONDS)).isTrue();
        assertThatThrownBy(() -> chat.chat(buyer, id, "two")).isInstanceOf(UseCaseException.class)
                .hasMessageContaining("会话");
        assertThatThrownBy(() -> chat.chat(buyer, UUID.randomUUID(), "three")).isInstanceOf(UseCaseException.class)
                .hasMessageContaining("繁忙");
        first.dispose();
        assertThat(stopped).isTrue();
        var second = chat.chat(buyer, id, "four").subscribe();
        chat.clear(buyer, id);
        assertThat(second.isDisposed()).isTrue();
        var third = chat.chat(buyer, id, "five").subscribe();
        chat.stop(new Actor("issuer", "other"), id);
        assertThat(third.isDisposed()).isFalse();
        chat.stop(buyer, id);
        assertThat(third.isDisposed()).isTrue();
        chat.chat(buyer, id, "six").subscribe().dispose();
    }
}
