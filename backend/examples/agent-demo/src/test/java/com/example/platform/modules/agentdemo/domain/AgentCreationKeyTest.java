package com.example.platform.modules.agentdemo.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AgentCreationKeyTest {
    @Test
    void preservesCaseAndPunctuationAtBothLengthLimits() {
        assertEquals("a", new AgentCreationKey("a").value());
        String prefix = "Az0._:-";
        String limit = prefix + "x".repeat(100 - prefix.length());
        assertEquals(limit, new AgentCreationKey(limit).value());
        assertThrows(AgentCreationKey.InvalidKey.class, () -> new AgentCreationKey(limit + "x"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" a", "a ", "x/y", "名字"})
    void rejectsInvalidKeysWithoutNormalizingThem(String key) {
        assertThrows(AgentCreationKey.InvalidKey.class, () -> new AgentCreationKey(key));
    }
}
