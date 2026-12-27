package com.example.platform.chat.service.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.config.CompactionSettings;
import com.example.platform.chat.domain.ChatInputs.Selection;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.domain.ChatState.Session;
import com.example.platform.chat.domain.ChatState.TurnSize;
import com.example.platform.chat.domain.ChatState.Usage;
import com.example.platform.chat.mapper.ChatMapper;
import com.example.platform.chat.mapper.CompactionMapper;
import com.example.platform.chat.service.model.ChatModels;
import com.example.platform.chat.service.model.PromptBudget;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class ChatContextUsageTest {
    private static final TurnSize SHORT = new TurnSize(1, 4, false, null, null);

    @Test
    void onlyAnAdditionalEligibleTurnProvesHistoryWasOmitted() {
        var full = ChatContextUsage.estimate(Collections.nCopies(100, SHORT), 100, 2000, "v");
        assertThat(full).isEqualTo(new ChatContextUsage.Report(2000, 100, "COMPLETE"));
        var clipped = ChatContextUsage.estimate(Collections.nCopies(101, SHORT), 100, 2010, "v");
        assertThat(clipped).isEqualTo(new ChatContextUsage.Report(2000, 100, "SCAN_LIMIT"));
    }

    @Test
    void includeAttachmentMarkerOnceAndStopAtFirstTurnThatCannotFit() {
        var turns = List.of(new TurnSize(4, 6, true, null, null), SHORT);
        int bytes = "问（历史附件未重发）答".getBytes(StandardCharsets.UTF_8).length + 16;
        assertThat(ChatContextUsage.estimate(turns, 100, bytes, "v"))
                .isEqualTo(new ChatContextUsage.Report(bytes, 1, "CAPACITY"));
        assertThat(ChatContextUsage.estimate(turns, 100, bytes - 1, "v"))
                .isEqualTo(new ChatContextUsage.Report(0, 0, "TURN_TOO_LARGE"));
    }

    @Test
    void previewReturnsOriginalBudgetAndLastUsageAlongsideTheEstimate() {
        var mapper = mock(ChatMapper.class);
        var settings = mock(ChatSettings.class);
        var models = mock(ChatModels.class);
        var selected = mock(ChatModels.Resolved.class);
        when(mapper.session("s", "owner")).thenReturn(new Session("s", "owner", "", null, null, null, 3));
        when(models.currentText("m")).thenReturn(selected);
        when(selected.inputBudget(settings)).thenReturn(new PromptBudget.InputBudget(2000, 0, 64, 0));
        when(selected.selection()).thenReturn(new Selection("m", "name", "p", "v", null, ChatOutputType.TEXT));
        when(settings.maxHistoryScan()).thenReturn(100);
        when(mapper.turnSizes("s", 0, 3, 101, false)).thenReturn(List.of(SHORT));
        var usage = new Usage(null, 3, null);
        when(mapper.lastUsage("s")).thenReturn(usage);
        var service = new ChatContextUsage(mapper, models, settings, mock(CompactionMapper.class),
                mock(CompactionSettings.class), mock(CompactionPlanner.class));

        assertThat(service.inspect("owner", "s", "m"))
                .isEqualTo(new ChatContextUsage.Details(2000, 20, 1, "COMPLETE", usage, null));
    }
}
