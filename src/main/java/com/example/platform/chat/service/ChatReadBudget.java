package com.example.platform.chat.service;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile(ChatSettings.PROFILE)
public class ChatReadBudget {
    private final Semaphore readers;

    public ChatReadBudget(ChatSettings settings) {
        readers = new Semaphore(settings.recoveryReaders());
    }

    public <T> T read(Supplier<T> query) {
        return read(query, 0);
    }

    // Already-admitted SSE readers can see the same terminal event at once.
    <T> T read(Supplier<T> query, long waitMillis) {
        try {
            if (!readers.tryAcquire(waitMillis, TimeUnit.MILLISECONDS)) {
                throw new ChatFailure(ChatError.TOO_MANY_REQUESTS);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ChatFailure(ChatError.TOO_MANY_REQUESTS);
        }
        try {
            return query.get();
        } finally {
            readers.release();
        }
    }
}
