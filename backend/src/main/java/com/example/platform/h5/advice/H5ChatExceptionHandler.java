package com.example.platform.h5.advice;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.common.web.ApiResponse;
import com.example.platform.common.web.ErrorCode;
import com.example.platform.framework.web.HttpReplies;
import com.example.platform.h5.controller.chat.H5ChatRunController;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Profile(ChatSettings.PROFILE)
@RestControllerAdvice(basePackageClasses = H5ChatRunController.class)
@Order(0)
public class H5ChatExceptionHandler {
    @ExceptionHandler(ChatFailure.class)
    ResponseEntity<ApiResponse<Void>> error(ChatFailure failure, HttpServletResponse response) {
        ErrorCode error = http(failure.error());
        var builder = ResponseEntity.status(error.status()).contentType(MediaType.APPLICATION_JSON)
                .cacheControl(CacheControl.noStore());
        if (error.status() == 429) {
            builder.header("Retry-After", "2");
        }
        return builder.body(HttpReplies.error(error, response));
    }

    public static ErrorCode http(ChatError reason) {
        return switch (reason) {
            case MODEL_CHANGED, CONFIRM_PROVIDER, PROVIDER_BLOCKED, ATTACHMENT_UNAVAILABLE, UNSUPPORTED_FILE,
                    CONTEXT_LIMIT -> new ChatHttpError(reason.code(), 400, "请核对模型、输入和附件");
            case INVALID_INPUT -> new ChatHttpError(reason.code(), 400, "请求参数无效");
            case NOT_FOUND -> new ChatHttpError(reason.code(), 404, "资源不存在");
            case SESSION_BUSY, KEY_CONFLICT, RETRY_NOT_ALLOWED -> new ChatHttpError(reason.code(), 409, "操作与当前状态冲突");
            case SYSTEM_BUSY -> new ChatHttpError(reason.code(), 429, "系统繁忙，请稍后重试");
            case TOO_MANY_REQUESTS -> new ChatHttpError(reason.code(), 429, "请求过多，请稍后重试");
            default -> new ChatHttpError(ChatError.DEPENDENCY_UNAVAILABLE.code(), 503, "服务暂时不可用");
        };
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<ApiResponse<Void>> unavailable(HttpServletResponse response) {
        return error(new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE), response);
    }

    private record ChatHttpError(String code, int status, String message) implements ErrorCode {}
}
