package com.example.platform.chat.domain;

/** Stable chat error codes for the HTTP and persisted task contracts. */
public enum ChatError {
    INVALID_INPUT, NOT_FOUND, SESSION_BUSY, KEY_CONFLICT, RETRY_NOT_ALLOWED,
    TOO_MANY_REQUESTS, DEPENDENCY_UNAVAILABLE, QUEUE_TIMEOUT, EXECUTOR_REJECTED,
    USER_CANCELLED, LEASE_EXPIRED, MODEL_TIMEOUT, OUTPUT_LIMIT, CONTEXT_LIMIT,
    MODEL_REFUSED, MODEL_ERROR, STREAM_BROKEN, UNKNOWN_FINISH, GENERATION_PAUSED;

    public String code() {
        return switch (this) {
            case INVALID_INPUT -> "VALIDATION_FAILED";
            case NOT_FOUND -> "NOT_FOUND";
            case SESSION_BUSY -> "SESSION_BUSY";
            case KEY_CONFLICT -> "KEY_CONFLICT";
            case RETRY_NOT_ALLOWED -> "RETRY_NOT_ALLOWED";
            case TOO_MANY_REQUESTS -> "TOO_MANY_REQUESTS";
            case DEPENDENCY_UNAVAILABLE -> "SERVICE_UNAVAILABLE";
            case QUEUE_TIMEOUT -> "QUEUE_TIMEOUT";
            case EXECUTOR_REJECTED -> "EXECUTOR_REJECTED";
            case USER_CANCELLED -> "USER_CANCELLED";
            case LEASE_EXPIRED -> "LEASE_EXPIRED";
            case MODEL_TIMEOUT -> "MODEL_TIMEOUT";
            case OUTPUT_LIMIT -> "OUTPUT_LIMIT";
            case CONTEXT_LIMIT -> "CONTEXT_LIMIT";
            case MODEL_REFUSED -> "MODEL_REFUSED";
            case MODEL_ERROR -> "MODEL_ERROR";
            case STREAM_BROKEN -> "STREAM_BROKEN";
            case UNKNOWN_FINISH -> "UNKNOWN_FINISH";
            case GENERATION_PAUSED -> "GENERATION_PAUSED";
        };
    }
}
