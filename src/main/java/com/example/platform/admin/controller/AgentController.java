package com.example.platform.admin.controller;

import com.example.platform.admin.dto.request.CreateAgentRequest;
import com.example.platform.admin.dto.response.ApiFailureSchema;
import com.example.platform.admin.dto.response.CreatedAgent;
import com.example.platform.agent.AgentModule;
import com.example.platform.agent.domain.AgentCreationKey;
import com.example.platform.agent.domain.AgentName;
import com.example.platform.agent.service.management.AgentCreationService;
import com.example.platform.common.web.ApiError;
import com.example.platform.common.web.ApiResponse;
import com.example.platform.framework.web.JsonResponseNegotiation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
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
@Profile(AgentModule.PROFILE)
@RequestMapping(AgentRoutes.ADMIN_AGENTS)
@SecurityScheme(name = AgentController.BEARER_AUTH, type = SecuritySchemeType.HTTP,
        scheme = "bearer", bearerFormat = "JWT")
public class AgentController {
    static final String BEARER_AUTH = "bearerAuth";
    private final AgentCreationService service;

    public AgentController(AgentCreationService service) {
        this.service = service;
    }

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "创建 Agent", description = """
            需要 `agent.write` 权限。同一签发方和主体使用相同幂等键及规范化名称重试，
            返回相同的 Agent ID。相同键用于不同名称时返回 409。
            """, security = @SecurityRequirement(name = BEARER_AUTH), responses = {
                @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201",
                        description = "创建成功或幂等重放", useReturnTypeSchema = true),
                @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400",
                        description = "VALIDATION_FAILED，名称、请求体或幂等键无效",
                        content = @Content(schema = @Schema(implementation = ApiFailureSchema.class))),
                @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401",
                        description = "UNAUTHENTICATED，需要有效的 Bearer 令牌",
                        content = @Content(schema = @Schema(implementation = ApiFailureSchema.class))),
                @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403",
                        description = "FORBIDDEN，缺少 agent.write 权限",
                        content = @Content(schema = @Schema(implementation = ApiFailureSchema.class))),
                @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "406",
                        description = "Accept 不允许 JSON，正文为空", content = @Content),
                @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409",
                        description = "IDEMPOTENCY_KEY_REUSED，同键用于不同名称",
                        content = @Content(schema = @Schema(implementation = ApiFailureSchema.class))),
                @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "415",
                        description = "UNSUPPORTED_MEDIA_TYPE，请求内容类型不受支持",
                        content = @Content(schema = @Schema(implementation = ApiFailureSchema.class))),
                @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "503",
                        description = "SERVICE_UNAVAILABLE，认证公钥服务暂时不可用",
                        content = @Content(schema = @Schema(implementation = ApiFailureSchema.class)))
            })
    public ApiResponse<CreatedAgent> create(
            @Parameter(description = "1 至 " + AgentCreationKey.MAX_LENGTH + " 个 ASCII 字母、数字或 ._:-")
            @RequestHeader("Idempotency-Key") String key,
            @RequestBody CreateAgentRequest request,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt actor,
            NativeWebRequest webRequest, HttpServletResponse response)
            throws HttpMediaTypeNotAcceptableException {
        JsonResponseNegotiation.requireAccepted(webRequest);
        // Validate both inputs before the transactional service acquires a connection.
        var name = new AgentName(request.name());
        var creationKey = new AgentCreationKey(key);
        String id = service.create(actor.getClaimAsString("iss"), actor.getSubject(), creationKey, name);
        return ApiResponse.success(new CreatedAgent(id), response.getHeader(ApiResponse.TRACE_HEADER));
    }

    @ExceptionHandler({AgentName.InvalidAgentName.class, AgentCreationKey.InvalidKey.class})
    public ResponseEntity<ApiResponse<Void>> invalidInput(IllegalArgumentException error, HttpServletResponse response) {
        String message = error instanceof AgentCreationKey.InvalidKey
                ? "Idempotency-Key 应为 1 至 " + AgentCreationKey.MAX_LENGTH + " 个字母、数字、点、下划线、冒号或连字符"
                : "名称应为 1 至 " + AgentName.MAX_CODE_POINTS + " 个字符，且不能包含控制字符";
        return ResponseEntity.status(ApiError.VALIDATION_FAILED.status()).body(ApiResponse.error(
                ApiError.VALIDATION_FAILED, message, response.getHeader(ApiResponse.TRACE_HEADER)));
    }

    @ExceptionHandler(AgentCreationService.KeyReused.class)
    public ResponseEntity<ApiResponse<Void>> keyConflict(HttpServletResponse response) {
        return ResponseEntity.status(ApiError.IDEMPOTENCY_KEY_REUSED.status()).body(ApiResponse.error(
                ApiError.IDEMPOTENCY_KEY_REUSED, response.getHeader(ApiResponse.TRACE_HEADER)));
    }
}
