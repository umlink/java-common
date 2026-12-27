package com.example.platform.chat.service.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatDeliveryMode;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatInputs.Options;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Accepted;
import com.example.platform.chat.domain.ChatState.Finalized;
import com.example.platform.chat.domain.ChatState.Session;
import com.example.platform.chat.domain.ChatState.View;
import com.example.platform.chat.mapper.ChatMapper;
import com.example.platform.chat.redis.RedisChatQuota;
import com.example.platform.chat.service.ChatReadBudget;
import com.example.platform.chat.service.context.ChatContextService;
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
    private final RedisChatQuota quota = mock(RedisChatQuota.class);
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
        var service = new ChatRunService(transactions, mock(ChatContextService.class), generation, quota,
                mock(ChatReadBudget.class));
        return service.send("owner", Instant.now().plusSeconds(60), "s", "key", "question", new Options(null, null, null, null, false));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cancellationReadsTheTerminalViewAndStopsTheWorkerOnce(boolean acknowledgementLost) {
        var service = new ChatRunService(tx, null, generation, quota, null);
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
        verifyNoInteractions(quota);
        if (acknowledgementLost) {
            verify(generation).reconcileCancellation("run", "owner");
        } else {
            verify(generation).onTerminal(cancelled);
        }
        verifyNoMoreInteractions(generation);
    }

    @Test
    void failedSqlBeforeCommitReleasesReservationWithoutReconciliation() {
        var mapper = mock(ChatMapper.class);
        when(mapper.session("s", "owner")).thenReturn(mock(Session.class));
        when(mapper.lockSession("s", "owner")).thenThrow(new BadSqlGrammarException("lock", "", null));
        var transactions = spy(new ChatRunTransactions(mapper, mock(ChatSettings.class), null, null, null));
        assertUnavailable(transactions);
        verify(transactions, never()).reconcile(argThat(request -> !request.starting));
        verify(quota).releaseRun(eq("owner"), anyString(), eq(true));
        verify(generation).queueFull();
        verifyNoMoreInteractions(generation);
    }

    @Test
    void lostCommitAcknowledgementReturnsCommittedCandidateWithoutRedispatchOrRelease() {
        failCommit();
        when(tx.reconcile(argThat(request -> !request.starting))).thenAnswer(invocation -> {
            var candidate = ArgumentCaptor.forClass(String.class);
            verify(quota).reserveRun(eq("owner"), candidate.capture());
            return accepted(candidate.getValue());
        });
        assertThat(send(tx).replayed()).isTrue();
        verify(quota, never()).releaseRun(anyString(), anyString(), anyBoolean());
        verify(generation).queueFull();
        verifyNoMoreInteractions(generation);
    }

    @Test
    void unavailablePrimaryDuringReconciliationRetainsReservation() {
        failCommit();
        when(tx.reconcile(argThat(request -> !request.starting)))
                .thenThrow(new DataAccessResourceFailureException("unavailable"));
        assertUnavailable(tx);
        verify(quota, never()).releaseRun(anyString(), anyString(), anyBoolean());
        verify(generation).queueFull();
        verifyNoMoreInteractions(generation);
    }

    @Test
    void confirmedAbsentCandidateReleasesReservation() {
        failCommit();
        assertUnavailable(tx);
        verify(quota).releaseRun(eq("owner"), anyString(), eq(true));
        verify(generation).queueFull();
        verifyNoMoreInteractions(generation);
    }

    @Test
    void duplicateKeyAfterRollbackReturnsWinnerAndReleasesUnusedReservation() {
        var winner = accepted("winner");
        when(tx.existing(argThat(request -> !request.starting))).thenReturn(null, winner);
        when(tx.accept(argThat(request -> !request.starting && request.retryId == null && request.options != null), anyString()))
                .thenThrow(new DuplicateKeyException("duplicate"));
        assertThat(send(tx)).isEqualTo(winner);
        verify(quota).releaseRun(eq("owner"), anyString(), eq(true));
        verify(generation).queueFull();
        verifyNoMoreInteractions(generation);
    }

    private void failCommit() {
        when(tx.accept(argThat(request -> !request.starting && request.retryId == null && request.options != null), anyString()))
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
