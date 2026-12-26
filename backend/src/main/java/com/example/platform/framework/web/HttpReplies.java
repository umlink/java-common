package com.example.platform.framework.web;

import com.example.platform.common.web.ApiResponse;
import com.example.platform.common.web.ErrorCode;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;

/** Build JSON bodies using the trace ID already assigned by the request filter. */
public final class HttpReplies {
    private HttpReplies() {}

    public static <T> ApiResponse<T> success(T data, HttpServletResponse response) {
        return ApiResponse.success(data, response.getHeader(ApiResponse.TRACE_HEADER));
    }

    public static ApiResponse<Void> error(ErrorCode error, HttpServletResponse response) {
        return error(error, error.message(), response);
    }

    public static ApiResponse<Void> error(ErrorCode error, String message, HttpServletResponse response) {
        // MVC clears the negotiated content type before invoking an exception handler.
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        return ApiResponse.error(error, message, response.getHeader(ApiResponse.TRACE_HEADER));
    }
}
