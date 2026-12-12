package com.example.platform.chat.domain;

public enum ChatRunStatus {
    PENDING("PENDING"), RUNNING("RUNNING"), COMPLETED("COMPLETED"), FAILED("FAILED"),
    INTERRUPTED("INTERRUPTED"), CANCELLED("CANCELLED");

    private final String code;

    ChatRunStatus(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    public static ChatRunStatus fromCode(String code) {
        for (var value : values()) {
            if (value.code.equals(code)) {
                return value;
            }
        }
        throw new IllegalArgumentException("Unknown chat run state");
    }

    public boolean terminal() {
        return this != PENDING && this != RUNNING;
    }

    public boolean retryable() {
        return this == FAILED || this == INTERRUPTED || this == CANCELLED;
    }
}
