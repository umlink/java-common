package com.example.platform.admin.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

/** OpenAPI schema for the JSON produced by ApiResponse.error. */
@Schema(requiredProperties = {"data"})
public record ApiFailureSchema(
        boolean success,
        String code,
        String message,
        @Schema(types = {"null"}) Void data,
        String traceId) {}
