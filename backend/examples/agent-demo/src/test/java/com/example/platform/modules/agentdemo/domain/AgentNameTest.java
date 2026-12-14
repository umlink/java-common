package com.example.platform.modules.agentdemo.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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

    @ParameterizedTest(name = "invalid UTF-16 sequence {index}")
    @ValueSource(strings = {"a\uD800b", "a\uDC00b"})
    void rejectsUnpairedSurrogates(String name) {
        assertThrows(AgentName.InvalidAgentName.class, () -> new AgentName(name));
    }
}
