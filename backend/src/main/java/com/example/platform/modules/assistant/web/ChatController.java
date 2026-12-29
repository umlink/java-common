package com.example.platform.modules.assistant.web;

import com.example.platform.common.Actor;
import com.example.platform.common.UseCaseException;
import com.example.platform.common.web.ApiResponse;
import com.example.platform.common.web.ApiError;
import com.example.platform.common.web.ProcurementPaths;
import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.framework.web.HttpReplies;
import com.example.platform.framework.web.documentation.ApiErrors;
import com.example.platform.modules.assistant.service.ChatService;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@Profile("procurement")
@RequestMapping(value = ProcurementPaths.CHAT, consumes = MediaType.APPLICATION_JSON_VALUE)
@SecurityRequirement(name = ApiSecurityConfig.BEARER_AUTH)
public class ChatController {
    private final ChatService chats;

    public ChatController(ChatService chats) {
        this.chats = chats;
    }

    public record Ask(UUID conversationId, String message, UUID recentOrder, String selectedSku) {
        String prompt() {
            if (conversationId == null || message == null || message.isBlank() || message.length() > 2000) {
                throw new UseCaseException(UseCaseException.Reason.INVALID, "需要会话 ID 和 1 至 2000 字的提问");
            }
            if (selectedSku != null && !selectedSku.matches("[a-zA-Z0-9_-]{1,32}")) {
                throw new UseCaseException(UseCaseException.Reason.INVALID, "商品标识不正确");
            }
            return message
                    + (selectedSku == null ? "" : "\n最近选中的商品 SKU（仅用于指代）：" + selectedSku)
                    + (recentOrder == null ? "" : "\n最近操作的采购单号（仅用于指代，须查工具确认）：" + recentOrder);
        }
    }

    public record Conversation(UUID conversationId) {
        UUID requiredId() {
            if (conversationId == null) {
                throw new UseCaseException(UseCaseException.Reason.INVALID, "需要会话 ID");
            }
            return conversationId;
        }
    }

    @PostMapping(produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @ApiErrors({ApiError.FORBIDDEN, ApiError.STATE_CONFLICT, ApiError.TOO_MANY_REQUESTS})
    @Operation(summary = "提问并流式返回 OpenUI 回复",
            description = "按消息返回 data、ui.delta 和 done 或 error，断开连接即停止。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "UTF-8 SSE",
            content = @Content(mediaType = MediaType.TEXT_EVENT_STREAM_VALUE, schema = @Schema(type = "string")))
    public SseEmitter chat(@Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestBody Ask ask, HttpServletResponse response) {
        var events = chats.chat(actor(jwt), ask.conversationId(), ask.prompt());
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Accel-Buffering", "no");
        return ChatStream.send(events, response.getHeader(ApiResponse.TRACE_HEADER));
    }

    @PostMapping(value = "/stop", produces = MediaType.APPLICATION_JSON_VALUE)
    @ApiErrors(ApiError.FORBIDDEN)
    @Operation(summary = "停止本轮生成，保留已完成的对话")
    public ApiResponse<Void> stop(@Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestBody Conversation request, HttpServletResponse response) {
        chats.stop(actor(jwt), request.requiredId());
        return HttpReplies.success(null, response);
    }

    @PostMapping(value = "/clear", produces = MediaType.APPLICATION_JSON_VALUE)
    @ApiErrors(ApiError.FORBIDDEN)
    @Operation(summary = "停止生成并清除当前会话")
    public ApiResponse<Void> clear(@Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestBody Conversation request, HttpServletResponse response) {
        chats.clear(actor(jwt), request.requiredId());
        return HttpReplies.success(null, response);
    }

    private Actor actor(Jwt jwt) {
        return new Actor(jwt.getClaimAsString("iss"), jwt.getSubject());
    }
}
