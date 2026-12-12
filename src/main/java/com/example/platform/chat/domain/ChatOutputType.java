package com.example.platform.chat.domain;

public enum ChatOutputType {
    TEXT("text"), IMAGE("image");

    private final String code;

    ChatOutputType(String code) { this.code = code; }

    public String code() { return code; }

    public static ChatOutputType fromCode(String code) {
        for (var type : values()) {
            if (type.code.equals(code)) return type;
        }
        throw new ChatFailure(ChatError.INVALID_INPUT);
    }

    public static ChatOutputType requested(String code) {
        return code == null ? TEXT : fromCode(code);
    }
}
