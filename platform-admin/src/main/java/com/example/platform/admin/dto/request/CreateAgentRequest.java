package com.example.platform.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;

public record CreateAgentRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "去除首尾空白后须有 1 至 120 个 Unicode 码点，且不得包含控制字符")
        String name) {}
