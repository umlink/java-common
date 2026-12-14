package com.example.platform.framework.web.documentation;

import io.swagger.v3.oas.annotations.media.Schema;

/** OpenAPI schema for the JSON produced by ApiResponse.error. */
@Schema(requiredProperties = {"data"})
public record ApiFailureSchema(
        String code,
        String message,
        @Schema(types = {"null"}) Void data,
        String traceId) {}
