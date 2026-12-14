package com.example.platform.chat.service.context;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.platform.chat.domain.ChatState.TurnSize;
import com.example.platform.chat.domain.ChatState.Usage;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class ChatContextUsageTest {
    private static final TurnSize SHORT = new TurnSize(1, 4, false, null, null);

    @Test
    void onlyAnAdditionalEligibleTurnProvesHistoryWasOmitted() {
        var full = ChatContextUsage.estimate(Collections.nCopies(100, SHORT), 100, 2000, null, "v");
        assertThat(full).isEqualTo(new ChatContextUsage.Report(2000, 2000, 100, "COMPLETE", null));
        var clipped = ChatContextUsage.estimate(Collections.nCopies(101, SHORT), 100, 2010, null, "v");
        assertThat(clipped).isEqualTo(new ChatContextUsage.Report(2010, 2000, 100, "SCAN_LIMIT", null));
    }

    @Test
    void includeAttachmentMarkerOnceAndStopAtFirstTurnThatCannotFit() {
        var turns = List.of(new TurnSize(4, 6, true, null, null), SHORT);
        int bytes = "问（历史附件未重发）答".getBytes(StandardCharsets.UTF_8).length + 16;
        var usage = new Usage(null, 3, null);
        assertThat(ChatContextUsage.estimate(turns, 100, bytes, usage, "v"))
                .isEqualTo(new ChatContextUsage.Report(bytes, bytes, 1, "CAPACITY", usage));
        assertThat(ChatContextUsage.estimate(turns, 100, bytes - 1, usage, "v"))
                .isEqualTo(new ChatContextUsage.Report(bytes - 1, 0, 0, "TURN_TOO_LARGE", usage));
    }
}
