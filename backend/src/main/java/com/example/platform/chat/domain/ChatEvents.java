package com.example.platform.chat.domain;

import java.util.List;

public final class ChatEvents {
    private ChatEvents() {}

    public record Event(long seq, String type, String text) {}

    public interface Reader extends AutoCloseable {
        List<Event> read(long after);
        @Override
        void close();
    }
}
