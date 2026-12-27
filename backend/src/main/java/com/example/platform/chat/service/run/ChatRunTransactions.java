package com.example.platform.chat.service.run;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatDeliveryMode;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatIdentity;
import com.example.platform.chat.domain.ChatInputs;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Accepted;
import com.example.platform.chat.domain.ChatState.Finalized;
import com.example.platform.chat.domain.ChatState.Lease;
import com.example.platform.chat.domain.ChatState.Run;
import com.example.platform.chat.domain.ChatState.SessionItem;
import com.example.platform.chat.domain.ChatState.Snapshot;
import com.example.platform.chat.domain.ChatState.StreamState;
import com.example.platform.chat.domain.ChatState.View;
import com.example.platform.chat.mapper.ChatInputMapper;
import com.example.platform.chat.mapper.ChatMapper;
import com.example.platform.chat.service.file.ChatFiles;
import com.example.platform.chat.service.model.ChatModels;
import com.example.platform.chat.service.model.PromptBudget;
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
    public Accepted existing(RunSubmission request) {
        if (mapper.session(request.sessionId, request.owner) == null) {
            if (request.starting && !mapper.isDeleted(request.sessionId, request.owner)) return null;
            throw new ChatFailure(ChatError.NOT_FOUND);
        }
        Run run = mapper.request(request.sessionId, request.key, false);
        return run == null ? null : replay(run, request.hash);
    }

    // The session row serializes writers. Avoid locking gaps for missing keys of unrelated sessions.
    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 3)
    public Accepted accept(RunSubmission request, String id) {
        // SQL failures here precede commit. The proxy rolls back before the caller releases quota.
        try {
            if (request.starting) mapper.insertSession(request.sessionId, request.owner, request.title);
            return insertAccepted(request, id);
        } catch (DuplicateKeyException conflict) {
            throw conflict;
        } catch (DataAccessException | TransactionException failure) {
            LOG.warn("chat_accept_rollback runId={} error={}", id, failure.getClass().getSimpleName());
            throw new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE);
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, timeout = 3)
    public Accepted reconcile(RunSubmission request) {
        // Wait for the original writer before interpreting an absent request as uncommitted.
        if (mapper.lockSession(request.sessionId, request.owner) == null) {
            if (request.starting && !mapper.isDeleted(request.sessionId, request.owner)) return null;
            throw new ChatFailure(ChatError.NOT_FOUND);
        }
        Run run = mapper.request(request.sessionId, request.key, true);
        return run == null ? null : replay(run, request.hash);
    }

    public SessionItem sessionItem(String owner, String id) {
        var session = mapper.session(id, owner);
        if (session == null) throw new ChatFailure(ChatError.NOT_FOUND);
        return new SessionItem(id, session.title(), session.createdAt(), session.updatedAt());
    }

    private Accepted insertAccepted(RunSubmission request, String id) {
        String owner = request.owner;
        String sessionId = request.sessionId;
        String retryId = request.retryId;
        var options = request.options;
        var session = mapper.lockSession(sessionId, owner);
        if (session == null) {
            throw new ChatFailure(ChatError.NOT_FOUND);
        }
        var prior = mapper.request(sessionId, request.key, true);
        if (prior != null) {
            return replay(prior, request.hash);
        }
        if (session.activeRunId() != null) {
            throw new ChatFailure(ChatError.SESSION_BUSY);
        }
        long seq = session.nextMessageSeq();
        String userId;
        String prefix = "";
        String question = request.text;
        var ids = options.attachmentIds();
        if (retryId == null) {
            userId = ChatIdentity.id();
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
            PromptBudget.remaining(resolved.inputBudget(settings), question, attachments, prefix);
        }
        if (retryId == null) {
            mapper.insertMessage(userId, sessionId, seq++, "user", question, ids.isEmpty() ? null : String.join(",", ids));
        }
        String assistant = ChatIdentity.id();
        mapper.insertMessage(assistant, sessionId, seq, "assistant", prefix, null);
        mapper.insertRun(id, sessionId, userId, assistant, request.key, request.hash, settings.queueSeconds(),
                options.continuation() ? retryId : null, resolved.selection());
        if (mapper.occupy(sessionId, id, seq + 1) != 1) {
            throw new IncorrectUpdateSemanticsDataAccessException("Locked chat session could not be occupied");
        }
        return new Accepted(id, ChatRunStatus.PENDING, userId, assistant, false);
    }

    // Only the immutable inputs of the locked row can be reused. Recheck ownership before sending.
    record Claim(Run pending, Lease lease) {}

    @Transactional(timeout = 3)
    Claim claim(String id, String instance) {
        Run run = mapper.lockRun(id);
        LocalDateTime now = mapper.databaseNow();
        if (run == null || run.status() != ChatRunStatus.PENDING || run.expired(now)) {
            return null;
        }
        LocalDateTime deadline = now.plus(settings.generationTimeout());
        LocalDateTime lease = limit(now.plusSeconds(ChatSettings.LEASE_SECONDS), deadline);
        if (mapper.claim(id, instance, lease, deadline, now) != 1) return null;
        return new Claim(run, new Lease(now, lease, deadline));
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
    public Finalized finish(String id, String instance, RunOutcome outcome) {
        return terminal(id, Transition.FINISH, instance, outcome);
    }

    @Transactional(timeout = 3)
    public Finalized cancel(String id, String owner) {
        return terminal(id, Transition.CANCEL, Objects.requireNonNull(owner), RunOutcome.cancelled());
    }

    @Transactional(timeout = 3)
    public Finalized reject(String id) {
        return terminal(id, Transition.REJECT, null, RunOutcome.interrupted(ChatError.EXECUTOR_REJECTED));
    }

    @Transactional(timeout = 3)
    public Finalized reap(String id) {
        return terminal(id, Transition.REAP, null, null);
    }

    private enum Transition { FINISH, CANCEL, REJECT, REAP }

    private Finalized terminal(String id, Transition transition, String actor, RunOutcome outcome) {
        String owner = transition == Transition.CANCEL ? actor : null;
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
        if (run.expired(now)) {
            outcome = RunOutcome.interrupted(expiryError(run, now));
        } else {
            boolean allowed = switch (transition) {
                case FINISH -> run.mayWrite(actor, now);
                case CANCEL -> true; // The session lock above checked the owner.
                case REJECT -> run.status() == ChatRunStatus.PENDING;
                case REAP -> false;
            };
            if (!allowed) return null;
        }
        long seq = run.snapshotSeq();
        var status = outcome.status();
        var finalSnapshot = outcome.snapshot();
        String imageId = outcome.imageId();
        if (status == ChatRunStatus.COMPLETED && run.outputType() == ChatOutputType.IMAGE) {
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
        String code = outcome.error() == null ? null : outcome.error().code();
        mapper.finish(id, status.code(), code, seq, outcome.usage(), outcome.providerId(), outcome.historyTokens());
        mapper.release(run.sessionId(), id);
        // Rejected submissions never entered the queue. The submitter releases them even on rollback.
        String queuedOwner = transition != Transition.REJECT && run.status() == ChatRunStatus.PENDING
                ? session.ownerId() : null;
        return new Finalized(id, status, run.deliveryMode(), code, true, queuedOwner);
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
}
