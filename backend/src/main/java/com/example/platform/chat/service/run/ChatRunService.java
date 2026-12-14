package com.example.platform.chat.service.run;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatIdentity;
import com.example.platform.chat.domain.ChatInputs;
import com.example.platform.chat.domain.ChatInputs.Options;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.domain.ChatState.Accepted;
import com.example.platform.chat.domain.ChatState.Finalized;
import com.example.platform.chat.domain.ChatState.SessionItem;
import com.example.platform.chat.domain.ChatState.StreamState;
import com.example.platform.chat.domain.ChatState.View;
import com.example.platform.chat.redis.RedisChatQuota;
import com.example.platform.chat.service.ChatReadBudget;
import com.example.platform.chat.service.context.ChatContextService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.UnexpectedRollbackException;

@Service
@Profile(ChatSettings.PROFILE)
public class ChatRunService {
    private static final Logger LOG = LoggerFactory.getLogger(ChatRunService.class);
    private static final Pattern GRAPHEME = Pattern.compile("\\X");
    private static final int TITLE_LENGTH = 12;
    private static final String TITLE_ELLIPSIS = "...";
    private final Semaphore imageSlot = new Semaphore(1);
    private final ChatRunTransactions tx;
    private final ChatContextService context;
    private final ChatGenerationService generation;
    private final RedisChatQuota quota;
    private final ChatReadBudget readers;

    public ChatRunService(ChatRunTransactions tx, ChatContextService context,
                          ChatGenerationService generation, RedisChatQuota quota, ChatReadBudget readers) {
        this.tx = tx;
        this.context = context;
        this.generation = generation;
        this.quota = quota;
        this.readers = readers;
    }

    public Accepted send(String owner, Instant expires, String sessionId, String key, String text, Options options) {
        context.validateQuestion(text, !options.attachmentIds().isEmpty());
        ChatInputs.validateKey(key);
        return submit(RunSubmission.send(owner, sessionId, key, text, options), expires);
    }

    public Started start(String owner, Instant expires, String key, String text, Options options) {
        ChatInputs.validateKey(key);
        context.validateQuestion(text, !options.attachmentIds().isEmpty());
        String seed = ChatIdentity.digest("chat-start", owner, key);
        String sessionId = UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8)).toString();
        String firstTitle = text.isBlank() ? "附件对话" : title(text);
        Accepted run = submit(RunSubmission.start(owner, sessionId, key, text, firstTitle, options), expires);
        return new Started(tx.sessionItem(owner, sessionId), run.replayed());
    }

    public Accepted regenerate(String owner, Instant expires, String oldRun, String key, Options options) {
        String sessionId = tx.sessionOf(oldRun, owner);
        ChatInputs.validateKey(key);
        return submit(RunSubmission.regenerate(owner, sessionId, key, oldRun, options), expires);
    }

    private static String title(String text) {
        String line = text.replaceAll("[\\p{Z}\\p{Cc}]+", " ").strip();
        var graphemes = GRAPHEME.matcher(line);
        int codePoints = 0;
        int prefixEnd = 0;
        for (int count = 0; graphemes.find(); count++) {
            codePoints += line.codePointCount(graphemes.start(), graphemes.end());
            if (count == TITLE_LENGTH || codePoints > ChatSettings.MAX_TITLE_CODE_POINTS) {
                return line.substring(0, prefixEnd) + TITLE_ELLIPSIS;
            }
            if (codePoints <= ChatSettings.MAX_TITLE_CODE_POINTS - TITLE_ELLIPSIS.length()) {
                prefixEnd = graphemes.end();
            }
        }
        return line;
    }

    private Accepted submit(RunSubmission request, Instant expires) {
        String owner = request.owner;
        Accepted prior = tx.existing(request);
        if (prior != null) {
            return prior;
        }
        boolean image = request.options.outputType() == ChatOutputType.IMAGE;
        if (generation.queueFull() || (image && !imageSlot.tryAcquire())) {
            prior = tx.existing(request);
            if (prior != null) return prior;
            throw new ChatFailure(ChatError.SYSTEM_BUSY);
        }
        boolean dispatched = false;
        try {
            Accepted result = accept(request);
            if (result.replayed()) return result;
            try {
                generation.enqueue(result.runId(), owner, expires, image ? imageSlot::release : () -> {});
                dispatched = true;
                return result;
            } catch (RejectedExecutionException ex) {
                try {
                    generation.notifyTerminal(tx.reject(result.runId()));
                } finally {
                    quota.releaseRun(owner, result.runId(), false);
                }
                return new Accepted(result.runId(), tx.view(result.runId(), owner).status(),
                        result.userMessageId(), result.assistantMessageId(), false);
            }
        } finally {
            if (image && !dispatched) imageSlot.release();
        }
    }

    private Accepted accept(RunSubmission request) {
        String owner = request.owner;
        String candidate = ChatIdentity.id();
        try {
            quota.reserveRun(owner, candidate);
        } catch (ChatFailure ex) {
            Accepted prior = tx.existing(request);
            if (prior != null) {
                return prior;
            }
            throw ex;
        }
        Accepted result;
        try {
            result = tx.accept(request, candidate);
        } catch (ChatFailure ex) {
            quota.releaseRun(owner, candidate, true);
            throw ex;
        } catch (DuplicateKeyException conflict) {
            quota.releaseRun(owner, candidate, true);
            Accepted prior = tx.existing(request);
            if (prior != null) return prior;
            LOG.warn("chat_accept_unrelated_duplicate runId={}", candidate);
            throw new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE);
        } catch (CannotCreateTransactionException | UnexpectedRollbackException failure) {
            quota.releaseRun(owner, candidate, true);
            LOG.warn("chat_accept_not_committed runId={} error={}", candidate, failure.getClass().getSimpleName());
            throw new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE);
        } catch (DataAccessException | TransactionException failure) {
            LOG.warn("chat_accept_unconfirmed runId={} error={}", candidate, failure.getClass().getSimpleName());
            return reconcile(request, candidate);
        }
        if (result.replayed()) quota.releaseRun(owner, candidate, true);
        return result;
    }

    private Accepted reconcile(RunSubmission request, String candidate) {
        String owner = request.owner;
        Accepted prior;
        try {
            prior = tx.reconcile(request);
        } catch (ChatFailure conflict) {
            if (conflict.error() == ChatError.KEY_CONFLICT) quota.releaseRun(owner, candidate, true);
            throw conflict;
        } catch (DataAccessException | TransactionException failure) {
            LOG.warn("chat_accept_reconcile_failed runId={} error={}", candidate, failure.getClass().getSimpleName());
            throw new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE);
        }
        if (prior == null || !candidate.equals(prior.runId())) quota.releaseRun(owner, candidate, true);
        if (prior == null) throw new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE);
        return prior;
    }

    public StreamState streamState(String owner, String id, long waitMillis) {
        return readers.read(() -> tx.streamState(id, owner), waitMillis);
    }

    public View view(String owner, String id) {
        return readers.read(() -> tx.view(id, owner));
    }

    public record Started(SessionItem session, boolean replayed) {}

    public View cancel(String owner, String id) {
        Finalized result;
        try {
            result = tx.cancel(id, owner);
        } catch (DataAccessException | TransactionException ex) {
            var current = tx.view(id, owner);
            if (current.status().terminal()) {
                generation.stopLocal(id);
                return current;
            }
            result = tx.cancel(id, owner);
        }
        if (result != null) {
            generation.stopLocal(id);
            generation.notifyTerminal(result);
        }
        return tx.view(id, owner);
    }
}
