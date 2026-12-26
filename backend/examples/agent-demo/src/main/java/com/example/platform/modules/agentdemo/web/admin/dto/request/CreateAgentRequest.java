package com.example.platform.modules.agentdemo.web.admin.dto.request;

import com.example.platform.modules.agentdemo.domain.AgentName;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "DemoCreateAgentRequest")
public record CreateAgentRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "去除首尾空白后须有 1 至 " + AgentName.MAX_CODE_POINTS
                        + " 个 Unicode 码点，且不得包含控制字符或未配对的代理码元")
        String name) {}
