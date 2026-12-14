package com.example.platform.modules.agentdemo.web.admin.controller;

import com.example.platform.common.web.ApiError;
import com.example.platform.common.web.ApiResponse;
import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.framework.web.HttpReplies;
import com.example.platform.framework.web.JsonResponseNegotiation;
import com.example.platform.framework.web.documentation.ApiErrors;
import com.example.platform.modules.agentdemo.AgentDemoModule;
import com.example.platform.modules.agentdemo.domain.AgentCreationKey;
import com.example.platform.modules.agentdemo.domain.AgentName;
import com.example.platform.modules.agentdemo.service.AgentCreationService;
import com.example.platform.modules.agentdemo.web.admin.AgentRoutes;
import com.example.platform.modules.agentdemo.web.admin.dto.request.CreateAgentRequest;
import com.example.platform.modules.agentdemo.web.admin.dto.response.CreatedAgent;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.NativeWebRequest;

@RestController
@Profile(AgentDemoModule.PROFILE)
@RequestMapping(AgentRoutes.ADMIN_AGENTS)
@SecurityRequirement(name = ApiSecurityConfig.BEARER_AUTH)
public class AgentController {
    private final AgentCreationService service;

    public AgentController(AgentCreationService service) {
        this.service = service;
    }

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "创建 Agent", description = """
            需要 `agent.write` 权限。同一签发方和主体使用相同幂等键及规范化名称重试，
            返回相同的 Agent ID。相同键用于不同名称时返回 409。
            """)
    @ApiErrors({ApiError.FORBIDDEN, ApiError.IDEMPOTENCY_KEY_REUSED})
    public ApiResponse<CreatedAgent> create(
            @Parameter(description = "1 至 " + AgentCreationKey.MAX_LENGTH + " 个 ASCII 字母、数字或 ._:-",
                    schema = @Schema(minLength = 1, maxLength = AgentCreationKey.MAX_LENGTH, pattern = AgentCreationKey.PATTERN))
            @RequestHeader("Idempotency-Key") String key,
            @RequestBody CreateAgentRequest request,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt actor,
            NativeWebRequest webRequest, HttpServletResponse response)
            throws HttpMediaTypeNotAcceptableException {
        JsonResponseNegotiation.requireAccepted(webRequest);
        AgentName name = new AgentName(request.name());
        String id = service.create(actor.getClaimAsString("iss"), actor.getSubject(), new AgentCreationKey(key), name);
        return HttpReplies.success(new CreatedAgent(id), response);
    }

    @ExceptionHandler({AgentName.InvalidAgentName.class, AgentCreationKey.InvalidKey.class})
    public ResponseEntity<ApiResponse<Void>> invalidInput(IllegalArgumentException error, HttpServletResponse response) {
        String message = error instanceof AgentCreationKey.InvalidKey
                ? "Idempotency-Key 应为 1 至 " + AgentCreationKey.MAX_LENGTH + " 个字母、数字、点、下划线、冒号或连字符"
                : error.getMessage();
        return ResponseEntity.status(ApiError.VALIDATION_FAILED.status()).body(HttpReplies.error(
                ApiError.VALIDATION_FAILED, message, response));
    }

    @ExceptionHandler(AgentCreationService.KeyReused.class)
    public ResponseEntity<ApiResponse<Void>> keyConflict(HttpServletResponse response) {
        return ResponseEntity.status(ApiError.IDEMPOTENCY_KEY_REUSED.status()).body(HttpReplies.error(
                ApiError.IDEMPOTENCY_KEY_REUSED, response));
    }
}
