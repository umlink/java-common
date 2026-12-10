package com.example.platform.agent.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AgentNameTest {
    @Test
    void nameLimitCountsUnicodeCodePointsAfterTrimming() {
        String limit = "🤖".repeat(120);
        assertEquals(limit, new AgentName(" " + limit + " ").value());
        assertThrows(AgentName.InvalidAgentName.class, () -> new AgentName(limit + "a"));
    }
}
