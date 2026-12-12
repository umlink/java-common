package com.example.platform.chat.service;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatIdentity;
import com.example.platform.chat.domain.ChatState.Accepted;
import com.example.platform.chat.domain.ChatState.Finalized;
import com.example.platform.chat.domain.ChatState.View;
import java.time.Instant;
import java.util.concurrent.RejectedExecutionException;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

@Service
@Profile(ChatSettings.PROFILE)
public class ChatRunService {
    private static final Pattern REQUEST_KEY = Pattern.compile("[a-zA-Z0-9._:-]{1,100}");
    private final ChatRunTransactions tx;
    private final ChatContextService context;
    private final ChatGenerationService generation;
    private final ChatRedis redis;
    private final ChatReadBudget readers;

    public ChatRunService(ChatRunTransactions tx, ChatContextService context,
                          ChatGenerationService generation, ChatRedis redis, ChatReadBudget readers) {
        this.tx = tx;
        this.context = context;
        this.generation = generation;
        this.redis = redis;
        this.readers = readers;
    }

    public Accepted send(String owner, Instant expires, String sessionId, String key, String text) {
        context.validateQuestion(text);
        return submit(owner, expires, sessionId, key, text, null);
    }

    public Accepted regenerate(String owner, Instant expires, String oldRun, String key) {
        return submit(owner, expires, tx.sessionOf(oldRun, owner), key, null, oldRun);
    }

    private Accepted submit(String owner, Instant expires, String sessionId, String key, String text, String retry) {
        if (key == null || !REQUEST_KEY.matcher(key).matches()) {
            throw new ChatFailure(ChatError.INVALID_INPUT);
        }
        String hash = ChatIdentity.digest(retry == null ? "send" : "regenerate", sessionId, retry == null ? text : retry);
        Accepted prior = tx.existing(owner, sessionId, key, hash);
        if (prior != null) {
            return prior;
        }
        String candidate = ChatIdentity.id();
        try {
            redis.reserveRun(owner, candidate);
        } catch (ChatFailure ex) {
            prior = tx.existing(owner, sessionId, key, hash);
            if (prior != null) {
                return prior;
            }
            throw ex;
        }
        Accepted result;
        try {
            result = tx.accept(owner, sessionId, candidate, key, hash, text, retry);
        } catch (ChatFailure ex) {
            redis.releaseRun(owner, candidate, true);
            throw ex;
        } catch (DataAccessException | TransactionException ex) {
            // Fresh transaction reconciles commit ambiguity. An accepted run is not dispatched again.
            prior = tx.existing(owner, sessionId, key, hash);
            if (prior == null || !candidate.equals(prior.runId())) {
                redis.releaseRun(owner, candidate, true);
            }
            if (prior == null) {
                throw new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE);
            }
            return prior;
        }
        if (result.replayed()) {
            redis.releaseRun(owner, candidate, true);
            return result;
        }
        try {
            generation.enqueue(result.runId(), owner, expires);
        } catch (RejectedExecutionException ex) {
            try {
                var terminal = tx.reject(result.runId());
                generation.notifyTerminal(terminal);
            } finally {
                redis.releaseRun(owner, candidate, false);
            }
            return new Accepted(result.runId(), tx.view(result.runId(), owner).status(),
                    result.userMessageId(), result.assistantMessageId(), false);
        }
        return result;
    }

    public View view(String owner, String id) {
        return readers.read(() -> tx.view(id, owner));
    }

    private void publishCancellation(Finalized result) {
        if (result != null && result.status().terminal()) {
            generation.stopLocal(result.runId());
        }
        generation.notifyTerminal(result);
    }

    public View cancel(String owner, String id) {
        try {
            publishCancellation(tx.cancel(id, owner));
        } catch (DataAccessException | TransactionException ex) {
            var current = tx.view(id, owner);
            if (!current.status().terminal()) {
                publishCancellation(tx.cancel(id, owner));
            }
        }
        View result = tx.view(id, owner);
        if (result.status().terminal()) {
            generation.stopLocal(id);
        }
        return result;
    }
}
