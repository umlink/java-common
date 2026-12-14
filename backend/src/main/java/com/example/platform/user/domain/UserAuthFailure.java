package com.example.platform.user.domain;

public final class UserAuthFailure extends RuntimeException {
    private final UserAuthError error;

    public UserAuthFailure(UserAuthError error) {
        super(error.name());
        this.error = error;
    }

    public UserAuthError error() {
        return error;
    }
}
