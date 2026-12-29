package com.example.platform.common.web;

/** Published codes survive Java enum renames and are covered by contract tests. */
public enum ApiError implements ErrorCode {
    REQUEST_REJECTED("REQUEST_REJECTED", 400, "请求无法处理"),
    VALIDATION_FAILED("VALIDATION_FAILED", 400, "请求参数无效"),
    UNAUTHENTICATED("UNAUTHENTICATED", 401, "需要有效的访问令牌"),
    FORBIDDEN("FORBIDDEN", 403, "没有操作权限"),
    NOT_FOUND("NOT_FOUND", 404, "资源不存在"),
    METHOD_NOT_ALLOWED("METHOD_NOT_ALLOWED", 405, "请求方法不受支持"),
    NOT_ACCEPTABLE("NOT_ACCEPTABLE", 406, "不支持请求的响应格式"),
    STATE_CONFLICT("STATE_CONFLICT", 409, "当前状态不允许此操作"),
    ALREADY_EXISTS("ALREADY_EXISTS", 409, "资源已存在"),
    IDEMPOTENCY_KEY_REUSED("IDEMPOTENCY_KEY_REUSED", 409, "同一幂等键已用于其他输入"),
    PAYLOAD_TOO_LARGE("PAYLOAD_TOO_LARGE", 413, "请求内容过大"),
    TOO_MANY_REQUESTS("TOO_MANY_REQUESTS", 429, "当前请求过多"),
    UNSUPPORTED_MEDIA_TYPE("UNSUPPORTED_MEDIA_TYPE", 415, "请求内容类型不受支持"),
    SERVICE_UNAVAILABLE("SERVICE_UNAVAILABLE", 503, "服务暂时不可用"),
    INTERNAL_ERROR("INTERNAL_ERROR", 500, "服务内部错误");

    private final String code;
    private final int status;
    private final String message;

    ApiError(String code, int status, String message) {
        this.code = code;
        this.status = status;
        this.message = message;
    }

    @Override
    public String code() {
        return code;
    }

    @Override
    public int status() {
        return status;
    }

    @Override
    public String message() {
        return message;
    }
}
