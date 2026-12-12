package com.example.platform.chat.service;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatDeliveryMode;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatIdentity;
import com.example.platform.chat.domain.ChatInputs;
import com.example.platform.chat.domain.ChatInputs.Options;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Accepted;
import com.example.platform.chat.domain.ChatState.Finalized;
import com.example.platform.chat.domain.ChatState.Lease;
import com.example.platform.chat.domain.ChatState.Run;
import com.example.platform.chat.domain.ChatState.SessionItem;
import com.example.platform.chat.domain.ChatState.Snapshot;
import com.example.platform.chat.domain.ChatState.StreamState;
import com.example.platform.chat.domain.ChatState.Usage;
import com.example.platform.chat.domain.ChatState.View;
import com.example.platform.chat.mapper.ChatInputMapper;
import com.example.platform.chat.mapper.ChatMapper;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.IncorrectUpdateSemanticsDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile(ChatSettings.PROFILE)
public class ChatRunTransactions {
    private static final Logger LOG = LoggerFactory.getLogger(ChatRunTransactions.class);
    private final ChatMapper mapper;
    private final ChatSettings settings;

    private final ChatInputMapper inputs;
    private final ChatModels models;
    private final ChatFiles files;

    public ChatRunTransactions(ChatMapper mapper, ChatSettings settings, ChatInputMapper inputs,
                               ChatModels models, ChatFiles files) {
        this.inputs = inputs;
        this.models = models;
        this.files = files;
        this.mapper = mapper;
        this.settings = settings;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true, timeout = 3)
    public Accepted existing(String owner, String sessionId, String key, String hash, boolean starting) {
        if (mapper.session(sessionId, owner) == null) {
            if (starting && !mapper.isDeleted(sessionId, owner)) return null;
            throw new ChatFailure(ChatError.NOT_FOUND);
        }
        Run run = mapper.request(sessionId, key, false);
        return run == null ? null : replay(run, hash);
    }

    // The session row serializes writers. Avoid locking gaps for missing keys of unrelated sessions.
    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 3)
    public Accepted accept(String owner, String sessionId, String id, String key, String hash,
                           String text, String retryId, String firstTitle, Options options) {
        // SQL failures here precede commit. The proxy rolls back before the caller releases quota.
        try {
            if (firstTitle != null) mapper.insertSession(sessionId, owner, firstTitle);
            return insertAccepted(owner, sessionId, id, key, hash, text, retryId, options);
        } catch (DuplicateKeyException conflict) {
            throw conflict;
        } catch (DataAccessException | TransactionException failure) {
            LOG.warn("chat_accept_rollback runId={} error={}", id, failure.getClass().getSimpleName());
            throw new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE);
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, timeout = 3)
    public Accepted reconcile(String owner, String sessionId, String key, String hash, boolean starting) {
        // Wait for the original writer before interpreting an absent request as uncommitted.
        if (mapper.lockSession(sessionId, owner) == null) {
            if (starting && !mapper.isDeleted(sessionId, owner)) return null;
            throw new ChatFailure(ChatError.NOT_FOUND);
        }
        Run run = mapper.request(sessionId, key, true);
        return run == null ? null : replay(run, hash);
    }

    public SessionItem sessionItem(String owner, String id) {
        var session = mapper.session(id, owner);
        if (session == null) throw new ChatFailure(ChatError.NOT_FOUND);
        return new SessionItem(id, session.title(), session.createdAt(), session.updatedAt());
    }

    private Accepted insertAccepted(String owner, String sessionId, String id, String key, String hash,
                                    String text, String retryId, Options options) {
        var session = mapper.lockSession(sessionId, owner);
        if (session == null) {
            throw new ChatFailure(ChatError.NOT_FOUND);
        }
        var prior = mapper.request(sessionId, key, true);
        if (prior != null) {
            return replay(prior, hash);
        }
        if (session.activeRunId() != null) {
            throw new ChatFailure(ChatError.SESSION_BUSY);
        }
        long seq = session.nextMessageSeq();
        String userId;
        String prefix = "";
        String question = text;
        var ids = options.attachmentIds();
        if (retryId == null) {
            userId = ChatIdentity.id();
            mapper.insertMessage(userId, sessionId, seq++, "user", text);
        } else {
            var target = mapper.lockRun(retryId);
            if (target == null || !sessionId.equals(target.sessionId()) || !target.status().retryable()) {
                throw new ChatFailure(ChatError.RETRY_NOT_ALLOWED);
            }
            var reply = mapper.message(target.assistantMessageId());
            if (reply.messageSeq() != seq - 1) throw new ChatFailure(ChatError.RETRY_NOT_ALLOWED);
            if (options.continuation()) {
                if (target.status() != ChatRunStatus.INTERRUPTED || target.outputType() != ChatOutputType.TEXT
                        || !ChatError.OUTPUT_LIMIT.code().equals(target.errorCode()) || reply.body().isBlank()) {
                    throw new ChatFailure(ChatError.RETRY_NOT_ALLOWED);
                }
                prefix = reply.body();
            }
            userId = target.userMessageId();
            var original = mapper.message(userId);
            question = original.body();
            ids = ChatInputs.ids(original.attachmentIds());
        }
        var resolved = models.select(sessionId, options, retryId);
        if (options.outputType() == ChatOutputType.TEXT) {
            var attachments = files.resolve(owner, sessionId, ids, resolved.choice(), retryId == null);
            ChatContextService.remaining(resolved.inputBudget(settings), question, attachments, prefix);
            if (retryId == null && !ids.isEmpty()) inputs.setFiles(userId, String.join(",", ids));
        }
        String assistant = ChatIdentity.id();
        mapper.insertMessage(assistant, sessionId, seq, "assistant", prefix);
        mapper.insertRun(id, sessionId, userId, assistant, key, hash, ChatSettings.QUEUE_SECONDS,
                options.continuation() ? retryId : null);
        inputs.selectModel(id, resolved.selection());
        if (mapper.occupy(sessionId, id, seq + 1) != 1) {
            throw new IncorrectUpdateSemanticsDataAccessException("Locked chat session could not be occupied");
        }
        return new Accepted(id, ChatRunStatus.PENDING, userId, assistant, false);
    }

    @Transactional(timeout = 3)
    public Lease claim(String id, String instance) {
        Run run = mapper.lockRun(id);
        LocalDateTime now = mapper.databaseNow();
        if (run == null || run.status() != ChatRunStatus.PENDING || run.expired(now)) {
            return null;
        }
        LocalDateTime deadline = now.plus(settings.generationTimeout());
        LocalDateTime lease = limit(now.plusSeconds(ChatSettings.LEASE_SECONDS), deadline);
        return mapper.claim(id, instance, lease, deadline, now) == 1 ? new Lease(now, lease, deadline) : null;
    }

    @Transactional(timeout = 3)
    public Lease renew(String id, String instance) {
        Run run = mapper.lockRun(id);
        LocalDateTime now = mapper.databaseNow();
        if (run == null || !run.mayWrite(instance, now)) {
            return null;
        }
        LocalDateTime lease = limit(now.plusSeconds(ChatSettings.LEASE_SECONDS), run.deadlineAt());
        // Once capped at the round deadline a no-op update is not a lost lease.
        if (lease.isAfter(run.leaseUntil()) && mapper.renew(id, instance, lease, now) != 1) {
            return null;
        }
        return new Lease(now, lease, run.deadlineAt());
    }

    @Transactional(timeout = 3)
    public boolean snapshot(String id, String instance, Snapshot snap, ChatDeliveryMode mode) {
        Run run = mapper.lockRun(id);
        if (run == null || !run.mayWrite(instance, mapper.databaseNow())) {
            return false;
        }
        if (run.snapshotSeq() > snap.seq()) {
            return mode == run.deliveryMode();
        }
        if (mode == ChatDeliveryMode.STREAM && run.deliveryMode() == ChatDeliveryMode.SNAPSHOT_ONLY) {
            return false;
        }
        if (run.snapshotSeq() == snap.seq()) {
            if (!Objects.equals(mapper.message(run.assistantMessageId()).body(), snap.text())) {
                throw new IllegalStateException("One snapshot sequence cannot refer to two texts");
            }
        } else {
            mapper.saveBody(run.assistantMessageId(), snap.text());
        }
        if (run.snapshotSeq() != snap.seq() || run.deliveryMode() != mode) {
            mapper.progress(id, snap.seq(), mode.code());
        }
        return true;
    }

    @Transactional(timeout = 3)
    public Finalized finish(String id, String instance, ChatRunStatus status, ChatError error,
                            Snapshot snapshot, Usage usage, String providerId, String imageId) {
        return terminal(id, null, instance, status, error, snapshot, usage, providerId, imageId);
    }

    @Transactional(timeout = 3)
    public Finalized cancel(String id, String owner) {
        return terminal(id, owner, null, ChatRunStatus.CANCELLED, ChatError.USER_CANCELLED, null, null, null, null);
    }

    @Transactional(timeout = 3)
    public Finalized reject(String id) {
        return terminal(id, null, null, ChatRunStatus.INTERRUPTED, ChatError.EXECUTOR_REJECTED, null, null, null, null);
    }

    @Transactional(timeout = 3)
    public Finalized reap(String id) {
        return terminal(id, null, null, ChatRunStatus.INTERRUPTED, null, null, null, null, null);
    }

    private Finalized terminal(String id, String owner, String instance, ChatRunStatus status, ChatError error,
                                Snapshot finalSnapshot, Usage usage, String providerId, String imageId) {
        Run observed = mapper.run(id);
        var session = observed == null ? null : mapper.lockSession(observed.sessionId(), owner);
        if (session == null) {
            throw new ChatFailure(ChatError.NOT_FOUND);
        }
        Run run = mapper.lockRun(id);
        if (run.status().terminal()) {
            return new Finalized(id, run.status(), run.deliveryMode(), run.errorCode(), false, null);
        }
        if (!id.equals(session.activeRunId())) {
            return null;
        }
        LocalDateTime now = mapper.databaseNow();
        boolean expired = run.expired(now);
        if (!expired && !mayFinish(run, instance, owner, error, now)) {
            return null;
        }
        long seq = run.snapshotSeq();
        if (expired) {
            status = ChatRunStatus.INTERRUPTED;
            error = expiryError(run, now);
            usage = null;
            providerId = null;
        } else if (status == ChatRunStatus.COMPLETED && run.outputType() == ChatOutputType.IMAGE) {
            if (imageId == null || inputs.publishGenerated(imageId, session.ownerId(), run.sessionId()) != 1
                    || inputs.setFiles(run.assistantMessageId(), imageId) != 1) {
                throw new IncorrectUpdateSemanticsDataAccessException("Generated image could not be attached");
            }
        } else if (finalSnapshot != null) {
            if (finalSnapshot.seq() < seq) {
                throw new IllegalStateException("Final snapshot cannot move backward");
            }
            mapper.saveBody(run.assistantMessageId(), finalSnapshot.text());
            seq = finalSnapshot.seq();
        }
        String code = error == null ? null : error.code();
        mapper.finish(id, status.code(), code, seq, usage, providerId);
        mapper.release(run.sessionId(), id);
        String queuedOwner = run.status() == ChatRunStatus.PENDING ? session.ownerId() : null;
        return new Finalized(id, status, run.deliveryMode(), code, true, queuedOwner);
    }

    private static boolean mayFinish(Run run, String instance, String owner, ChatError error, LocalDateTime now) {
        if (owner != null) {
            return true;
        }
        if (instance != null) {
            return run.mayWrite(instance, now);
        }
        return error == ChatError.EXECUTOR_REJECTED && run.status() == ChatRunStatus.PENDING;
    }

    private static ChatError expiryError(Run run, LocalDateTime now) {
        if (run.status() == ChatRunStatus.PENDING) {
            return ChatError.QUEUE_TIMEOUT;
        }
        return run.deadlineAt().isAfter(now) ? ChatError.LEASE_EXPIRED : ChatError.MODEL_TIMEOUT;
    }

    public StreamState streamState(String id, String owner) {
        var state = mapper.streamState(id, owner);
        if (state == null) throw new ChatFailure(ChatError.NOT_FOUND);
        return state;
    }

    public View view(String id, String owner) {
        var view = mapper.view(id, owner);
        if (view == null) {
            throw new ChatFailure(ChatError.NOT_FOUND);
        }
        return view;
    }

    public String sessionOf(String runId, String owner) {
        Run run = mapper.run(runId);
        if (run == null || mapper.session(run.sessionId(), owner) == null) {
            throw new ChatFailure(ChatError.NOT_FOUND);
        }
        return run.sessionId();
    }

    String prompt(String messageId) {
        return mapper.message(messageId).body();
    }

    public Run run(String id) {
        return mapper.run(id);
    }

    public List<String> expiredPending() {
        return mapper.expiredPending(ChatSettings.REAP_BATCH);
    }

    public List<String> expiredRunning() {
        return mapper.expiredRunning(ChatSettings.REAP_BATCH);
    }

    private static Accepted replay(Run run, String hash) {
        if (!run.requestHash().equals(hash)) {
            throw new ChatFailure(ChatError.KEY_CONFLICT);
        }
        return new Accepted(run.id(), run.status(), run.userMessageId(), run.assistantMessageId(), true);
    }

    private static LocalDateTime limit(LocalDateTime requested, LocalDateTime deadline) {
        return requested.isBefore(deadline) ? requested : deadline;
    }

    public static Duration remaining(Lease lease) {
        return Duration.between(lease.now(), lease.leaseUntil());
    }
}
