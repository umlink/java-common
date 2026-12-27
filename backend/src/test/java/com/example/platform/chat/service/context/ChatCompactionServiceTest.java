package com.example.platform.chat.service.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.platform.chat.config.ChatCatalog;
import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.config.CompactionSettings;
import com.example.platform.chat.domain.ChatCompaction.Job;
import com.example.platform.chat.domain.ChatCompaction.Receipt;
import com.example.platform.chat.domain.ChatCompaction.Request;
import com.example.platform.chat.domain.ChatCompaction.Summary;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatInputs.Options;
import com.example.platform.chat.domain.ChatInputs.Selection;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Session;
import com.example.platform.chat.domain.ChatState.Turn;
import com.example.platform.chat.domain.ChatState.TurnSize;
import com.example.platform.chat.domain.ChatState.Usage;
import com.example.platform.chat.mapper.ChatInputMapper;
import com.example.platform.chat.mapper.ChatMapper;
import com.example.platform.chat.mapper.CompactionMapper;
import com.example.platform.chat.provider.ChatModel;
import com.example.platform.chat.redis.RedisChatQuota;
import com.example.platform.chat.service.context.ChatCompactionTransactions.Accepted;
import com.example.platform.chat.service.model.ChatModels;
import com.example.platform.chat.service.model.PromptBudget;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ChatCompactionServiceTest {
    private final CompactionSettings config = new CompactionSettings(true, false, 85, 40, 2048, Duration.ofSeconds(30));

    private final ChatCompactionTransactions tx = mock(ChatCompactionTransactions.class);
    private final CompactionMapper jobs = mock(CompactionMapper.class);
    private final RedisChatQuota quota = mock(RedisChatQuota.class);
    private final ChatModel model = mock(ChatModel.class);

    @Test
    void automaticThresholdUsesMeasuredHistoryForTheSelectedModel() {
        var settings = mock(ChatSettings.class);
        when(settings.maxHistoryScan()).thenReturn(100);
        var model = mock(ChatModels.Resolved.class);
        when(model.selection()).thenReturn(new Selection(
                "m", "name", "p", "v", null, ChatOutputType.TEXT));
        when(model.inputBudget(settings)).thenReturn(
                new PromptBudget.InputBudget(2000, 0, 64, 0));
        var planner = new CompactionPlanner(mock(ChatMapper.class), settings, config);
        var turns = List.of(new TurnSize(3, 1400, false, 500, "v"), new TurnSize(1, 1500, false, 500, "v"));
        assertThat(planner.plan("s", null, turns, model, true).skip()).isEqualTo("BELOW_THRESHOLD");
    }

    private static ChatModels.Resolved textModel(ChatSettings settings, Integer contextTokens, int scan) {
        when(settings.modelUrl()).thenReturn("https://api.deepseek.com/chat/completions");
        when(settings.model()).thenReturn("deepseek-flash");
        when(settings.systemPrompt()).thenReturn("");
        when(settings.contextTokens()).thenReturn(contextTokens);
        when(settings.maxOutputTokens()).thenReturn(null);
        when(settings.maxOutputBytes()).thenReturn(65536);
        when(settings.maxHistoryScan()).thenReturn(scan);
        return new ChatModels(mock(ChatInputMapper.class), new ChatCatalog(null, null, false, null),
                settings).currentText("default");
    }

    @Test
    void reservesOnlyTheOutputLimitSentWithTheSummaryRequest() {
        var settings = mock(ChatSettings.class);
        var model = textModel(settings, 16_384, 100);
        var mapper = mock(ChatMapper.class);
        var planner = new CompactionPlanner(mapper, settings, config);
        var latest = new TurnSize(3, 100, false, null, null);
        String version = model.selection().modelVersion();
        for (boolean measured : List.of(false, true)) {
            // The target share caps output at 702 tokens. A smaller replacement cost further limits it to 386.
            Integer history = measured ? 1600 : null;
            int bytes = measured ? 15_380 : 15_064;
            var turn = new Turn(1, "q".repeat(14_000), "a".repeat(bytes - 14_000), false, history, version);
            var exact = new TurnSize(1, bytes, false, history, version);
            var plan = planner.plan("s", null, List.of(latest, exact), model, false);
            assertThat(plan.skip()).isNull();
            when(mapper.completedTurns("s", 0, 2, 100)).thenReturn(List.of(turn));
            int input = planner.messages("s", null, plan).stream()
                    .mapToInt(m -> PromptBudget.weight((String) m.content())).sum();
            assertThat(input + plan.maxTokens()).isEqualTo(16_384);
            var over = new TurnSize(1, bytes + 1, false, history, version);
            assertThat(planner.plan("s", null, List.of(latest, over), model, false).skip())
                    .isEqualTo("NO_FITTING_HISTORY");
        }
    }

    @Test
    void readsOldestSizesOnlyWhenTheRecentPageCannotProveTheBoundary() {
        var settings = mock(ChatSettings.class);
        var model = textModel(settings, 16_384, 2);
        var mapper = mock(ChatMapper.class);
        var planner = new CompactionPlanner(mapper, settings, config);
        var latest = new TurnSize(9, 100, false, null, null);
        var next = new TurnSize(7, 3300, false, null, null);
        var extra = new TurnSize(5, 2400, false, null, null);
        var old = new Summary(1, 5, "abc", "default");
        var recent = List.of(latest, next, extra);
        var complete = planner.plan("s", old, recent, model, false);
        assertThat(complete.through()).isEqualTo(7);
        assertThat(complete.inputUnits()).isEqualTo(CompactionPlanner.summaryCost(old) + 3316);
        verifyNoInteractions(mapper);

        var earliest = new TurnSize(3, 1200, false, null, null);
        when(mapper.turnSizes("s", 0, 9, 2, true)).thenReturn(List.of(earliest, extra));
        var clipped = planner.plan("s", null, recent, model, false);
        assertThat(clipped.through()).isEqualTo(5);
        assertThat(clipped.inputUnits()).isEqualTo(3632);
        verify(mapper).turnSizes("s", 0, 9, 2, true);
    }

    @Test
    void oldSummaryDoesNotMakeASmallIncrementWorthAnotherCall() {
        var settings = mock(ChatSettings.class);
        var target = textModel(settings, null, 100);
        var mapper = mock(ChatMapper.class);
        var planner = new CompactionPlanner(mapper, settings, config);
        var old = new Summary(1, 1, "x".repeat(1200), "default");
        var latest = new TurnSize(5, 100, false, null, null);
        var measured = new TurnSize(3, 3000, false, 600, target.selection().modelVersion());
        assertThat(planner.plan("s", old, List.of(latest, measured), target, false).skip()).isEqualTo("NO_SAVINGS");
        for (int size : List.of(1023, 1024)) {
            var turn = new TurnSize(3, size - ChatContextService.turnCost(0, false), false, null, null);
            var plan = planner.plan("s", old, List.of(latest, turn), target, false);
            if (size == 1023) assertThat(plan.skip()).isEqualTo("NO_SAVINGS");
            else assertThat(plan.through()).isEqualTo(3);
        }
        verifyNoInteractions(mapper);
    }

    @Test
    void acceptingAJobDoesNotRestartItsReservationTimeout() {
        var chat = mock(ChatMapper.class);
        var models = mock(ChatModels.class);
        var planner = mock(CompactionPlanner.class);
        var transactions = new ChatCompactionTransactions(chat, jobs, models, planner, mock(ChatSettings.class), config);
        var options = new Options("default", "version", null, List.of(), false);
        var selected = mock(ChatModels.Resolved.class);
        when(chat.lockSession("s", "owner")).thenReturn(new Session("s", "owner", "", null, null, null, 5));
        when(models.select("s", options, null)).thenReturn(selected);
        when(planner.plan(eq("s"), isNull(), any(), eq(selected), eq(false)))
                .thenReturn(new CompactionPlanner.Plan(1, 1200, 1200, 1199, 280, null));

        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        var accepted = (Accepted) transactions.accept("owner", "j", new Request("s", false, "manual", "hash"), options, deadline);
        assertThat(accepted.deadline()).isEqualTo(deadline);
        var remaining = ArgumentCaptor.forClass(Long.class);
        verify(jobs).insert(eq(accepted.job()), isNull(), remaining.capture());
        assertThat(remaining.getValue()).isBetween(1L, 10000L);
    }

    private ChatCompactionService readyToSummarize() {
        var job = new Job("j", new Request("s", false, "manual", "hash"), null, 0, 1);
        var plan = new CompactionPlanner.Plan(1, 1200, 1200, 1199, 280, null);
        when(tx.accept(anyString(), anyString(), any(), any(), anyLong())).thenReturn(
                new Accepted(job, null, plan, System.nanoTime() + config.timeout().toNanos()));
        when(jobs.claim("j")).thenReturn(1);
        when(jobs.valid("j", "owner")).thenReturn(true);
        when(quota.mayStartCompaction("owner", "j")).thenReturn(true);
        return new ChatCompactionService(config, tx, jobs, quota, model, mock(CompactionPlanner.class));
    }

    @Test
    void onlyNewManualSkipCountsAgainstTheRateLimit() {
        var chat = mock(ChatMapper.class);
        var models = mock(ChatModels.class);
        var planner = mock(CompactionPlanner.class);
        var enabled = new CompactionSettings(true, true, 85, 40, 2048, Duration.ofSeconds(30));
        var transactions = new ChatCompactionTransactions(chat, jobs, models, planner, mock(ChatSettings.class), enabled);
        var service = new ChatCompactionService(enabled, transactions, jobs, quota, model, planner);
        var session = new Session("s", "owner", "", null, null, null, 5);
        when(chat.session("s", "owner")).thenReturn(session);
        when(chat.lockSession("s", "owner")).thenReturn(session);
        when(models.select(eq("s"), any(), isNull())).thenReturn(mock(ChatModels.Resolved.class));
        when(planner.plan(eq("s"), isNull(), any(), any(), anyBoolean()))
                .thenReturn(CompactionPlanner.Plan.skip("NO_HISTORY"));
        var options = new Options("default", "version", null, List.of(), false);
        var replay = new Request("s", false, "race", options.digest("s", "", null));
        when(jobs.receipt(replay)).thenReturn(null, new Receipt("prior", replay.hash()));
        var expiry = Instant.now().plusSeconds(60);
        try {
            String id = service.compact("owner", expiry, "s", "manual", "default", "version", false);
            verify(quota).releaseCompaction("owner", id, false);
            verify(jobs).insert(any(), eq("NO_HISTORY"), anyLong());
            assertThat(service.compact("owner", expiry, "s", "race", "default", "version", false)).isEqualTo("prior");
            verify(quota).releaseCompaction(eq("owner"), anyString(), eq(true));
            service.afterAnswer("owner", expiry, "s", "automatic", "default", "version");
            verify(quota, timeout(3000).times(2)).releaseCompaction(eq("owner"), anyString(), eq(true));
            verify(jobs, never()).claim(anyString());
            verifyNoInteractions(model);
        } finally {
            service.shutdown();
        }
    }

    @Test
    void failedAdmissionRefundsTheReservationAndKeepsTheOriginalError() {
        var service = new ChatCompactionService(config, tx, jobs, quota, model, mock(CompactionPlanner.class));
        var failure = new ChatFailure(ChatError.SESSION_BUSY);
        when(tx.accept(anyString(), anyString(), any(), any(), anyLong())).thenThrow(failure);
        try {
            assertThatThrownBy(() -> service.compact("owner", Instant.MAX, "s", "manual", "default", "version", false))
                    .isSameAs(failure);
            verify(quota).releaseCompaction(eq("owner"), anyString(), eq(true));
            verifyNoInteractions(model);
        } finally {
            service.shutdown();
        }
    }

    @Test
    void expiryDuringFinalJobLookupPreventsSummaryCall() {
        var service = readyToSummarize();
        try {
            when(jobs.valid("j", "owner")).thenAnswer(invocation -> {
                Thread.sleep(100);
                return true;
            });
            service.compact("owner", Instant.now().plusMillis(50), "s", "manual", "default", "version", false);
            verify(quota, timeout(3000)).releaseCompaction("owner", "j", false);
            verify(jobs).valid("j", "owner");
            verify(jobs).finish("j", "FAILED", "GENERATION_PAUSED", null, null);
            verifyNoInteractions(model);
        } finally {
            service.shutdown();
        }
    }

    @Test
    void oversizedSummaryStillRecordsFinalUsageWithoutPublishing() throws Exception {
        var service = readyToSummarize();
        var call = mock(ChatModel.Call.class);
        var usage = new Usage(275, 217, 492);
        when(model.summarize(anyString(), any(), any(), any(), anyInt())).thenReturn(call);
        when(call.next(any())).thenReturn(new ChatModel.Delta("大".repeat(400)), new ChatModel.Delta("末尾"),
                new ChatModel.End(ChatRunStatus.COMPLETED, null, usage, null));
        try {
            service.compact("owner", Instant.now().plusSeconds(60), "s", "manual", "default", "version", false);
            verify(jobs, timeout(3000)).finish("j", "SKIPPED", "NO_SAVINGS", null, usage);
            verify(tx, never()).publish(any(), any(), any(), anyInt(), any());
        } finally {
            service.shutdown();
        }
    }
}
