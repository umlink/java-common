package com.example.platform.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RedisNamespaceTest {
    @Test
    void keepsExistingNamespaceSyntaxAndReservesBracesForAccountKeys() {
        assertThat(RedisNamespace.isValid("A")).isTrue();
        assertThat(RedisNamespace.isValid("demo:v1.2_test-3")).isTrue();
        assertThat(RedisNamespace.isValid("x".repeat(64))).isTrue();
        assertThat(RedisNamespace.isValid("x".repeat(65))).isFalse();
        assertThat(RedisNamespace.isValid(null)).isFalse();
        assertThat(RedisNamespace.isValid("")).isFalse();
        assertThat(RedisNamespace.isValid("demo:{shared}")).isFalse();
        assertThat(RedisNamespace.isValid("demo *")).isFalse();
    }
}
