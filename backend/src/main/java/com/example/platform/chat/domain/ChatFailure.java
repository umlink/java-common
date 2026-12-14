package com.example.platform.chat.domain;

public final class ChatFailure extends RuntimeException {
    private final ChatError error;

    public ChatFailure(ChatError error) {
        super(error.code());
        this.error = error;
    }

    public ChatError error() {
        return error;
    }
}
