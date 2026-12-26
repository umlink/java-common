package com.example.platform.agent.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AgentNameTest {
    @Test
    void nameLimitCountsUnicodeCodePointsAfterTrimming() {
        String limit = "🤖".repeat(120);
        assertEquals(limit, new AgentName(" " + limit + " ").value());
        assertThrows(AgentName.InvalidAgentName.class, () -> new AgentName(limit + "a"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" \t ", "A\nB", "A\u007fB", "A\ud800", "\udc00B"})
    void rejectsMissingBlankControlOrUnpairedSurrogate(String value) {
        assertThrows(AgentName.InvalidAgentName.class, () -> new AgentName(value));
    }
}
