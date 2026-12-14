package com.example.platform.user.web;

import com.example.platform.common.web.ApiError;
import com.example.platform.common.web.ErrorCode;
import com.example.platform.user.domain.UserAuthError;

public final class UserAuthErrors {
    private UserAuthErrors() {}

    public static ErrorCode http(UserAuthError error) {
        return switch (error) {
            case INVALID_INPUT -> ApiError.VALIDATION_FAILED;
            case FORBIDDEN -> ApiError.FORBIDDEN;
            case UNAVAILABLE -> ApiError.SERVICE_UNAVAILABLE;
            case INVALID_CREDENTIALS -> new PublicError("INVALID_CREDENTIALS", 401, "账号或密码错误");
            case SESSION_EXPIRED -> new PublicError("SESSION_EXPIRED", 401, "登录已失效");
            case USER_EXISTS -> new PublicError("USER_EXISTS", 409, "账号已存在");
            case TOO_MANY_ATTEMPTS -> new PublicError("TOO_MANY_ATTEMPTS", 429, "登录尝试过多，请稍后再试");
        };
    }

    private record PublicError(String code, int status, String message) implements ErrorCode {}
}
