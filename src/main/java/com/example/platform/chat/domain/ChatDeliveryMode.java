package com.example.platform.chat.domain;

public enum ChatDeliveryMode {
    STREAM("STREAM"), SNAPSHOT_ONLY("SNAPSHOT_ONLY");

    private final String code;

    ChatDeliveryMode(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    public static ChatDeliveryMode fromCode(String code) {
        for (var value : values()) {
            if (value.code.equals(code)) {
                return value;
            }
        }
        throw new IllegalArgumentException("Unknown chat delivery mode");
    }
}
