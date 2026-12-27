package com.example.platform.chat.service.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatDeliveryMode;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatInputs.Options;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Lease;
import com.example.platform.chat.domain.ChatState.Run;
import com.example.platform.chat.domain.ChatState.Session;
import com.example.platform.chat.domain.ChatState.Snapshot;
import com.example.platform.chat.mapper.ChatInputMapper;
import com.example.platform.chat.mapper.ChatMapper;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.dao.IncorrectUpdateSemanticsDataAccessException;

class ChatRunTransactionsTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 12, 5, 0);
    private final ChatMapper mapper = Mockito.mock(ChatMapper.class);
    private final ChatInputMapper inputs = Mockito.mock(ChatInputMapper.class);
    private ChatRunTransactions tx;

    @BeforeEach
    void setup() {
        ChatSettings settings = Mockito.mock(ChatSettings.class);
        when(settings.generationTimeout()).thenReturn(Duration.ofSeconds(120));
        tx = new ChatRunTransactions(mapper, settings, inputs, null, null);
        when(mapper.databaseNow()).thenReturn(NOW);
    }

    @Test
    void pendingExactlyAtDeadlineCannotClaim() {
        when(mapper.lockRun("r")).thenReturn(run(ChatRunStatus.PENDING, 0, NOW));
        assertThat(tx.claim("r", "a")).isNull();
        verify(mapper, never()).claim(anyString(), anyString(), any(), any(), any());
    }

    @Test
    void claimReturnsLockedInputsAndLeaseOnlyAfterTheConditionalUpdateSucceeds() {
        var pending = run(ChatRunStatus.PENDING, 0, NOW.plusSeconds(10));
        var lease = new Lease(NOW, NOW.plusSeconds(ChatSettings.LEASE_SECONDS), NOW.plusSeconds(120));
        when(mapper.lockRun("r")).thenReturn(pending);
        when(mapper.claim("r", "a", lease.leaseUntil(), lease.deadlineAt(), NOW)).thenReturn(0, 1);

        assertThat(tx.claim("r", "a")).isNull();
        assertThat(tx.claim("r", "a")).isEqualTo(new ChatRunTransactions.Claim(pending, lease));
    }

    @Test
    void onlyUnclaimedExpiredRunsCanReleaseCapacityBeforeWorkerExit() {
        when(mapper.lockSession("s", null)).thenReturn(new Session("s", "owner", "", NOW, NOW, "r", 3));
        for (var status : List.of(ChatRunStatus.PENDING, ChatRunStatus.RUNNING)) {
            var run = run(status, 0, NOW);
            when(mapper.run("r")).thenReturn(run);
            when(mapper.lockRun("r")).thenReturn(run);
            var result = tx.reap("r");
            assertThat(result.queuedOwner()).isEqualTo(status == ChatRunStatus.PENDING ? "owner" : null);
        }
    }

    @Test
    void staleOrOutOfOrderSnapshotsDoNotOverwriteText() {
        when(mapper.lockRun("r")).thenReturn(run(ChatRunStatus.RUNNING, 11, NOW.plusSeconds(15)));
        assertThat(tx.snapshot("r", "wrong", new Snapshot(12, "wrong"), ChatDeliveryMode.STREAM)).isFalse();
        assertThat(tx.snapshot("r", "a", new Snapshot(10, "old"), ChatDeliveryMode.STREAM)).isTrue();
        verify(mapper, never()).saveBody(anyString(), anyString());
    }

    @Test
    void cancellingPreservesLastSnapshotAndReleasesMatchingRun() {
        Run run = run(ChatRunStatus.RUNNING, 8, NOW.plusSeconds(20));
        when(mapper.run("r")).thenReturn(run);
        when(mapper.lockRun("r")).thenReturn(run);
        when(mapper.lockSession("s", "owner")).thenReturn(new Session("s", "owner", "", NOW, NOW, "r", 3));
        var result = tx.cancel("r", "owner");
        assertThat(result.status()).isEqualTo(ChatRunStatus.CANCELLED);
        verify(mapper).finish("r", "CANCELLED", ChatError.USER_CANCELLED.code(), 8, null, null, null);
        verify(mapper).release("s", "r");
        verify(mapper, never()).saveBody(anyString(), anyString());
    }

    @Test
    void admissionReturnsExistingTaskBeforeCheckingOccupancy() {
        when(mapper.lockSession("s", "owner")).thenReturn(new Session("s", "owner", "", NOW, NOW, "r", 3));
        when(mapper.request("s", "key", true)).thenReturn(run(ChatRunStatus.RUNNING, 8, NOW.plusSeconds(20)));
        var options = new Options(null, null, null, null, false);
        assertThat(tx.accept(RunSubmission.send("owner", "s", "key", "text", options), "new").runId()).isEqualTo("r");
        assertThatThrownBy(() -> tx.accept(RunSubmission.send("owner", "s", "key", "changed", options), "new"))
                .isInstanceOfSatisfying(ChatFailure.class, f -> assertThat(f.error()).isEqualTo(ChatError.KEY_CONFLICT));
        verify(mapper, never()).insertRun(anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyInt(), any(), any());
    }

    @Test
    void liveRunRejectsReaperQueueRejectionAndForeignWorker() {
        imageRun(ChatRunStatus.RUNNING, NOW.plusSeconds(5));
        assertThat(tx.reap("r")).isNull();
        assertThat(tx.reject("r")).isNull();
        assertThat(tx.finish("r", "b", RunOutcome.interrupted(ChatError.MODEL_TIMEOUT))).isNull();
        verify(mapper, never()).release("s", "r");
        Mockito.verifyNoInteractions(inputs);
    }

    private void imageRun(ChatRunStatus status, LocalDateTime deadline) {
        var run = new Run("r", "s", "u", "a1", "key", "hash", status, "a", deadline, deadline, deadline,
                0, ChatDeliveryMode.STREAM, null, ChatOutputType.IMAGE, null);
        when(mapper.run("r")).thenReturn(run);
        when(mapper.lockRun("r")).thenReturn(run);
        when(mapper.lockSession("s", null)).thenReturn(new Session("s", "owner", "", NOW, NOW, "r", 3));
    }

    @Test
    void cancelledOrExpiredImageCannotPublishALateObject() {
        imageRun(ChatRunStatus.CANCELLED, NOW.plusSeconds(5));
        assertThat(tx.finish("r", "a", RunOutcome.image(ChatRunStatus.COMPLETED, null, "p", "img")).changed()).isFalse();
        imageRun(ChatRunStatus.RUNNING, NOW);
        assertThat(tx.finish("r", "a", RunOutcome.image(ChatRunStatus.COMPLETED, null, "p", "img")).status())
                .isEqualTo(ChatRunStatus.INTERRUPTED);
        Mockito.verifyNoInteractions(inputs);
    }

    @Test
    void imageCompletionRequiresStagingAndTheAssistantPlaceholder() {
        imageRun(ChatRunStatus.RUNNING, NOW.plusSeconds(5));
        when(inputs.publishGenerated("img", "owner", "s")).thenReturn(0, 1);
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> tx.finish("r", "a", RunOutcome.image(ChatRunStatus.COMPLETED, null, "p", "img")))
                    .isInstanceOf(IncorrectUpdateSemanticsDataAccessException.class);
        }
        verify(mapper, never()).release("s", "r");
        verify(inputs).setFiles("a1", "img");
    }

    private static Run run(ChatRunStatus status, long seq, LocalDateTime deadline) {
        var hash = new Options(null, null, null, null, false).digest("s", "text", null);
        return new Run("r", "s", "u", "a1", "key", hash, status, "a", deadline, deadline, deadline,
                seq, ChatDeliveryMode.STREAM, null, ChatOutputType.TEXT, null);
    }
}
