package com.example.platform.common.web;

/** Business JSON contract. Factories keep success, code and payload consistent. */
public final class ApiResponse<T> {
    public static final String TRACE_HEADER = "X-Trace-Id";
    public static final String OK = "OK";

    private final String code;
    private final String message;
    private final T data;
    private final String traceId;

    private ApiResponse(String code, String message, T data, String traceId) {
        this.code = code;
        this.message = message;
        this.data = data;
        this.traceId = traceId;
    }

    public static <T> ApiResponse<T> success(T data, String traceId) {
        return new ApiResponse<>(OK, "成功", data, traceId);
    }

    public static ApiResponse<Void> error(ErrorCode error, String traceId) {
        return error(error, error.message(), traceId);
    }

    public static ApiResponse<Void> error(ErrorCode error, String publicMessage, String traceId) {
        String code = error.code();
        if (code == null || code.isBlank() || OK.equals(code)) {
            throw new IllegalArgumentException("A failure requires a distinct error code");
        }
        return new ApiResponse<>(code, publicMessage, null, traceId);
    }

    public boolean isSuccess() {
        return OK.equals(code);
    }

    public String getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    public T getData() {
        return data;
    }

    public String getTraceId() {
        return traceId;
    }
}
