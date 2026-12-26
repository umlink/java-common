package com.example.platform.modules.agentdemo.web.admin.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "DemoCreatedAgent")
public record CreatedAgent(String id) {}
