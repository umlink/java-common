package com.example.platform.framework.web;

import com.example.platform.common.web.ApiResponse;
import com.example.platform.common.web.ErrorCode;
import jakarta.servlet.http.HttpServletResponse;

/** Build business JSON with the trace ID set by the response filter. HTTP headers remain endpoint-specific. */
public final class HttpReplies {
    private HttpReplies() {}

    public static <T> ApiResponse<T> success(T data, HttpServletResponse response) {
        return ApiResponse.success(data, response.getHeader(ApiResponse.TRACE_HEADER));
    }

    public static ApiResponse<Void> error(ErrorCode error, HttpServletResponse response) {
        return error(error, error.message(), response);
    }

    public static ApiResponse<Void> error(ErrorCode error, String message, HttpServletResponse response) {
        return ApiResponse.error(error, message, response.getHeader(ApiResponse.TRACE_HEADER));
    }
}
