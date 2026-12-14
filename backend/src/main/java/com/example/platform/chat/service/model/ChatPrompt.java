package com.example.platform.chat.service.model;

import com.example.platform.chat.domain.ChatInputs.Stored;
import com.example.platform.chat.domain.ChatState.Input;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Load file bytes only when an authorized generation is about to submit its model request. */
public record ChatPrompt(List<Input> history, String question, List<Stored> attachments, String prefix,
                         int historyCost, long checkAfterBytes, Function<Stored, byte[]> attachmentReader) {
    public byte[] read(Stored attachment) {
        return attachmentReader.apply(attachment);
    }

    public List<Input> messages(Object content) {
        var result = new ArrayList<>(history);
        result.add(new Input("user", content));
        if (!prefix.isEmpty()) {
            result.add(new Input("assistant", prefix));
            result.add(new Input("user", PromptBudget.CONTINUE_PROMPT));
        }
        return result;
    }
}
