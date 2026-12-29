package com.example.platform.modules.assistant.tool;

import com.example.platform.common.Actor;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.ai.chat.model.ToolContext;

/** One tool invocation produces the same typed result for the UI and for the model. */
public final class TurnData {
    public record Data(String ref, String kind, Object filter, Object value) {}

    private final Actor actor;
    private final List<Data> pending = new ArrayList<>();
    private final List<String> context = new ArrayList<>();

    public TurnData(Actor actor) {
        this.actor = actor;
    }

    static TurnData from(ToolContext context) {
        return (TurnData) context.getContext().get("turn");
    }

    Actor actor() {
        return actor;
    }

    synchronized Data query(String kind, Object input, Supplier<?> operation) {
        // Detail lookups use a single identifier. Only lists and aggregates have reusable filters.
        var result = new Data("r" + (context.size() + 1), kind, input instanceof String ? null : input, operation.get());
        pending.add(result);
        context.add(kind + " " + input);
        return result;
    }

    public synchronized List<Data> drain() {
        var batch = List.copyOf(pending);
        pending.clear();
        return batch;
    }

    public String summary() {
        return String.join(", ", context);
    }
}
