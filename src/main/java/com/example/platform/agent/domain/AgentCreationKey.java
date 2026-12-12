package com.example.platform.agent.domain;

import java.util.regex.Pattern;

/** Case-sensitive creation key, scoped to one issuer and subject. */
public record AgentCreationKey(String value) {
    public static final int MAX_LENGTH = 100;
    private static final Pattern FORMAT = Pattern.compile("[a-zA-Z0-9._:-]{1," + MAX_LENGTH + "}");

    public AgentCreationKey {
        if (value == null || !FORMAT.matcher(value).matches()) {
            throw new InvalidKey();
        }
    }

    public static final class InvalidKey extends IllegalArgumentException {}
}
