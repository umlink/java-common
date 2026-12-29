package com.example.platform.common;

/** Expected business failures shared by the HTTP and assistant entry points. */
public final class UseCaseException extends RuntimeException {
    public enum Reason { INVALID, MISSING, CONFLICT, REUSED_KEY, BUSY, UNAVAILABLE }

    private final Reason reason;

    public UseCaseException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
