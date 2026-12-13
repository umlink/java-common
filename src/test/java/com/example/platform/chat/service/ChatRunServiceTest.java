package com.example.platform.chat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatDeliveryMode;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Accepted;
import com.example.platform.chat.domain.ChatState.Finalized;
import com.example.platform.chat.domain.ChatState.Session;
import com.example.platform.chat.domain.ChatState.View;
import com.example.platform.chat.mapper.ChatMapper;
import com.example.platform.chat.domain.ChatInputs.Options;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.transaction.TransactionSystemException;

class ChatRunServiceTest {
    private final ChatRunTransactions tx = mock(ChatRunTransactions.class);
    private final ChatRedis redis = mock(ChatRedis.class);
    private final ChatGenerationService generation = mock(ChatGenerationService.class);

    @Test
    void saturatedRecoveryReaderReportsLocalCapacityAndReleasesAfterFailure() {
        var settings = mock(ChatSettings.class);
        when(settings.recoveryReaders()).thenReturn(1);
        var budget = new ChatReadBudget(settings);
        assertThatThrownBy(() -> budget.read(() -> budget.read(() -> "unreachable")))
                .isInstanceOfSatisfying(ChatFailure.class, ex -> assertThat(ex.error()).isEqualTo(ChatError.SYSTEM_BUSY));
        assertThat(budget.read(() -> "available")).isEqualTo("available");
    }

    private Accepted send(ChatRunTransactions transactions) {
        var service = new ChatRunService(transactions, mock(ChatContextService.class), generation, redis,
                mock(ChatReadBudget.class));
        return service.send("owner", Instant.now().plusSeconds(60), "s", "key", "question", new Options(null, null, null, null, false));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cancellationReadsTheTerminalViewAndStopsTheWorkerOnce(boolean acknowledgementLost) {
        var service = new ChatRunService(tx, null, generation, redis, null);
        var terminal = mock(View.class);
        var cancelled = new Finalized("run", ChatRunStatus.CANCELLED, ChatDeliveryMode.STREAM,
                ChatError.USER_CANCELLED.code(), true, null);
        when(terminal.status()).thenReturn(ChatRunStatus.CANCELLED);
        when(tx.view("run", "owner")).thenReturn(terminal);
        if (acknowledgementLost) {
            when(tx.cancel("run", "owner")).thenThrow(new TransactionSystemException("lost commit reply"));
        } else {
            when(tx.cancel("run", "owner")).thenReturn(cancelled);
        }
        assertThat(service.cancel("owner", "run")).isSameAs(terminal);
        verify(tx).cancel("run", "owner");
        verify(tx).view("run", "owner");
        verify(generation).stopLocal("run");
        if (!acknowledgementLost) verify(generation).notifyTerminal(cancelled);
    }

    @Test
    void failedSqlBeforeCommitReleasesReservationWithoutReconciliation() {
        var mapper = mock(ChatMapper.class);
        when(mapper.session("s", "owner")).thenReturn(mock(Session.class));
        when(mapper.lockSession("s", "owner")).thenThrow(new BadSqlGrammarException("lock", "", null));
        var transactions = spy(new ChatRunTransactions(mapper, mock(ChatSettings.class), null, null, null));
        assertUnavailable(transactions);
        verify(transactions, never()).reconcile(anyString(), anyString(), anyString(), anyString(), eq(false));
        verify(redis).releaseRun(eq("owner"), anyString(), eq(true));
        verify(generation).queueFull();
        verifyNoMoreInteractions(generation);
    }

    @Test
    void lostCommitAcknowledgementReturnsCommittedCandidateWithoutRedispatchOrRelease() {
        failCommit();
        when(tx.reconcile(anyString(), anyString(), anyString(), anyString(), eq(false))).thenAnswer(invocation -> {
            var candidate = ArgumentCaptor.forClass(String.class);
            verify(redis).reserveRun(eq("owner"), candidate.capture());
            return accepted(candidate.getValue());
        });
        assertThat(send(tx).replayed()).isTrue();
        verify(redis, never()).releaseRun(anyString(), anyString(), anyBoolean());
        verify(generation).queueFull();
        verifyNoMoreInteractions(generation);
    }

    @Test
    void unavailablePrimaryDuringReconciliationRetainsReservation() {
        failCommit();
        when(tx.reconcile(anyString(), anyString(), anyString(), anyString(), eq(false)))
                .thenThrow(new DataAccessResourceFailureException("unavailable"));
        assertUnavailable(tx);
        verify(redis, never()).releaseRun(anyString(), anyString(), anyBoolean());
        verify(generation).queueFull();
        verifyNoMoreInteractions(generation);
    }

    @Test
    void confirmedAbsentCandidateReleasesReservation() {
        failCommit();
        assertUnavailable(tx);
        verify(redis).releaseRun(eq("owner"), anyString(), eq(true));
        verify(generation).queueFull();
        verifyNoMoreInteractions(generation);
    }

    @Test
    void duplicateKeyAfterRollbackReturnsWinnerAndReleasesUnusedReservation() {
        var winner = accepted("winner");
        when(tx.existing(anyString(), anyString(), anyString(), anyString(), eq(false))).thenReturn(null, winner);
        when(tx.accept(anyString(), anyString(), anyString(), anyString(), anyString(), anyString(), isNull(), isNull(), org.mockito.ArgumentMatchers.any(Options.class)))
                .thenThrow(new DuplicateKeyException("duplicate"));
        assertThat(send(tx)).isEqualTo(winner);
        verify(redis).releaseRun(eq("owner"), anyString(), eq(true));
        verify(generation).queueFull();
        verifyNoMoreInteractions(generation);
    }

    private void failCommit() {
        when(tx.accept(anyString(), anyString(), anyString(), anyString(), anyString(), anyString(), isNull(), isNull(), org.mockito.ArgumentMatchers.any(Options.class)))
                .thenThrow(new TransactionSystemException("commit not acknowledged"));
    }

    private void assertUnavailable(ChatRunTransactions transactions) {
        assertThatThrownBy(() -> send(transactions)).isInstanceOfSatisfying(ChatFailure.class,
                ex -> assertThat(ex.error()).isEqualTo(ChatError.DEPENDENCY_UNAVAILABLE));
    }

    private static Accepted accepted(String id) {
        return new Accepted(id, ChatRunStatus.PENDING, "user-message", "reply", true);
    }
}
