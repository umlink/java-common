package com.example.platform.agent.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CreationKeyTest {
    @Test
    void preservesCaseAndAllowedCharactersAtBothLengthLimits() {
        assertNotEquals(new CreationKey("a"), new CreationKey("A"));
        String limit = "Az09._:-" + "k".repeat(92);
        assertEquals(limit, new CreationKey(limit).value());
        assertThrows(CreationKey.InvalidKey.class, () -> new CreationKey(limit + "k"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" key", "key ", "k ey", "key\n", "key/", "中文"})
    void rejectsInvalidInputWithoutTrimming(String value) {
        assertThrows(CreationKey.InvalidKey.class, () -> new CreationKey(value));
    }
}
