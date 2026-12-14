package com.example.platform.agent.domain;

import java.util.regex.Pattern;

/** Agent creation keys are case-sensitive and must be preserved exactly for replay. */
public record CreationKey(String value) {
    public static final int MAX_LENGTH = 100;
    public static final String PATTERN = "^[a-zA-Z0-9._:-]{1," + MAX_LENGTH + "}$";
    private static final Pattern VALID_KEY = Pattern.compile(PATTERN);

    public CreationKey {
        if (value == null || !VALID_KEY.matcher(value).matches()) {
            throw new InvalidKey();
        }
    }

    public static final class InvalidKey extends IllegalArgumentException {}
}
