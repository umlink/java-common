package com.example.platform.agent.domain;

/** Canonical display name used for creation and idempotent request comparison. */
public record AgentName(String value) {
    public static final int MAX_CODE_POINTS = 120;

    public AgentName {
        if (value == null) {
            throw new InvalidAgentName();
        }
        value = value.strip();
        if (value.isEmpty() || value.codePointCount(0, value.length()) > MAX_CODE_POINTS
                || value.codePoints().anyMatch(cp -> Character.isISOControl(cp)
                        || Character.getType(cp) == Character.SURROGATE)) {
            throw new InvalidAgentName();
        }
    }

    public static final class InvalidAgentName extends IllegalArgumentException {
        public InvalidAgentName() {
            super("名称应为 1 至 " + MAX_CODE_POINTS + " 个字符，且不能包含控制字符");
        }
    }
}
