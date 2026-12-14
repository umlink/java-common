package com.example.platform.h5.controller.chat;

import static com.example.platform.h5.controller.chat.ChatHttp.JSON;
import static com.example.platform.h5.controller.chat.ChatHttp.owner;
import static com.example.platform.h5.controller.chat.ChatHttp.result;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatInputs;
import com.example.platform.chat.domain.ChatState.ActiveRun;
import com.example.platform.chat.domain.ChatState.History;
import com.example.platform.chat.domain.ChatState.Message;
import com.example.platform.chat.domain.ChatState.SessionItem;
import com.example.platform.chat.domain.ChatState.SessionPage;
import com.example.platform.chat.service.ChatReadBudget;
import com.example.platform.chat.service.session.ChatSessionService;
import com.example.platform.common.web.ApiResponse;
import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.h5.controller.ChatRoutes;
import com.example.platform.h5.controller.chat.ChatApiDocs.ChatErrors;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletResponse;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile(ChatSettings.PROFILE)
@RequestMapping(ChatRoutes.ROOT)
@SecurityRequirement(name = ApiSecurityConfig.BEARER_AUTH)
public class H5ChatSessionController {
    private final ChatSessionService sessions;
    private final ChatReadBudget reads;

    public H5ChatSessionController(ChatSessionService sessions,
            ChatReadBudget reads) {
        this.sessions = sessions;
        this.reads = reads;
    }

    @PostMapping(value = "/sessions", produces = JSON, consumes = JSON)
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiResponse<SessionItem>> create(@AuthenticationPrincipal Jwt actor,
            @RequestBody(required = false) CreateSession request, HttpServletResponse response) {
        return result(HttpStatus.CREATED, sessions.create(owner(actor), request == null ? null : request.title()), response);
    }

    @GetMapping(value = "/sessions", produces = JSON)
    @ChatErrors(ChatError.SYSTEM_BUSY)
    public ResponseEntity<ApiResponse<SessionPage>> sessions(@AuthenticationPrincipal Jwt actor,
            @RequestParam(required = false) LocalDateTime beforeUpdatedAt,
            @RequestParam(required = false) String beforeId, @RequestParam(defaultValue = "20") int size,
            HttpServletResponse response) {
        return result(HttpStatus.OK, reads.read(() -> sessions.list(owner(actor), beforeUpdatedAt, beforeId, size)), response);
    }

    @PostMapping(value = "/sessions/{id}/rename", produces = JSON, consumes = JSON)
    @ChatErrors(ChatError.NOT_FOUND)
    public ResponseEntity<ApiResponse<SessionItem>> rename(@AuthenticationPrincipal Jwt actor, @PathVariable String id,
            @RequestBody RenameSession request, HttpServletResponse response) {
        return result(HttpStatus.OK, sessions.rename(owner(actor), id, request.title()), response);
    }

    @PostMapping(value = "/sessions/{id}/delete", produces = JSON)
    @ChatErrors({ChatError.NOT_FOUND, ChatError.SESSION_BUSY})
    public ResponseEntity<ApiResponse<Void>> delete(@AuthenticationPrincipal Jwt actor, @PathVariable String id,
            HttpServletResponse response) {
        sessions.hide(owner(actor), id);
        return result(HttpStatus.OK, null, response);
    }

    @GetMapping(value = "/sessions/{id}/messages", produces = JSON)
    @ChatErrors({ChatError.NOT_FOUND, ChatError.SYSTEM_BUSY})
    public ResponseEntity<ApiResponse<HistoryResult>> history(@AuthenticationPrincipal Jwt actor, @PathVariable String id,
            @RequestParam(required = false) Long beforeMessageSeq, @RequestParam(defaultValue = "20") int size,
            HttpServletResponse response) {
        return result(HttpStatus.OK, new HistoryResult(reads.read(() -> sessions.history(owner(actor), id, beforeMessageSeq, size))), response);
    }

    public record CreateSession(String title) {}

    @Schema(requiredProperties = "title")
    public record RenameSession(@Schema(description = "非空白，最多 120 个 Unicode 码点") String title) {}

    public record HistoryResult(List<MessageResult> messages, Long nextBeforeMessageSeq, ActiveResult activeRun) {
        HistoryResult(History history) {
            this(history.messages().stream().map(m -> new MessageResult(m, history)).toList(), history.nextBeforeMessageSeq(),
                    history.activeRun() == null ? null : new ActiveResult(history.activeRun()));
        }
    }

    public record MessageResult(String id, long messageSeq, String role, String body, LocalDateTime createdAt,
                                String runId, String status, Long snapshotSeq, String errorCode, String modelId, String modelName,
                                String provider, String reasoningEffort, String outputType, List<ChatInputs.FileInfo> attachments,
                                @Schema(description = "助手生成结束时间（UTC，无偏移）。用户消息和进行中的回复为空",
                                        types = {"string", "null"}) LocalDateTime finishedAt) {
        MessageResult(Message message, History history) {
            this(message.id(), message.messageSeq(), message.role(), message.body(), message.createdAt(),
                    message.runId(), message.status() == null ? null : message.status().code(), message.snapshotSeq(), message.errorCode(),
                    message.modelId(), message.modelName(), message.provider(), message.effort(),
                    message.outputType() == null ? null : message.outputType().code(),
                    ChatInputs.ids(message.attachmentIds()).stream().map(id -> history.files().getOrDefault(id,
                            new ChatInputs.FileInfo(id, "附件已失效", "", 0))).toList(), message.finishedAt());
        }
    }

    public record ActiveResult(String runId, String assistantMessageId, String status) {
        ActiveResult(ActiveRun active) {
            this(active.runId(), active.assistantMessageId(), active.status().code());
        }
    }
}
