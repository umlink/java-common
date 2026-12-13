package com.example.platform.infrastructure;

public final class RedisNamespace {
    private RedisNamespace() {}

    public static boolean isValid(String value) {
        // Braces are reserved for the account hash tag in multi-key scripts.
        return value != null && value.matches("[a-zA-Z0-9._:-]{1,64}");
    }
}
