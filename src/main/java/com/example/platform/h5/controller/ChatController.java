package com.example.platform.h5.controller;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatCompaction.Status;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatIdentity;
import com.example.platform.chat.domain.ChatInputs;
import com.example.platform.chat.domain.ChatInputs.Options;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.domain.ChatState.Accepted;
import com.example.platform.chat.domain.ChatState.ActiveRun;
import com.example.platform.chat.domain.ChatState.History;
import com.example.platform.chat.domain.ChatState.Message;
import com.example.platform.chat.domain.ChatState.SessionItem;
import com.example.platform.chat.domain.ChatState.SessionPage;
import com.example.platform.chat.domain.ChatState.Usage;
import com.example.platform.chat.domain.ChatState.View;
import com.example.platform.chat.service.ChatCompactionService;
import com.example.platform.chat.service.ChatContextUsage;
import com.example.platform.chat.service.ChatFiles;
import com.example.platform.chat.service.ChatModels;
import com.example.platform.chat.service.ChatReadBudget;
import com.example.platform.chat.service.ChatRunService;
import com.example.platform.chat.service.ChatSessionService;
import com.example.platform.chat.service.PrivateObjects;
import com.example.platform.common.web.ApiFailureSchema;
import com.example.platform.common.web.ApiResponse;
import com.example.platform.common.web.ErrorCode;
import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.h5.stream.ChatStream;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletResponse;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@Profile(ChatSettings.PROFILE)
@RequestMapping(ChatRoutes.ROOT)
@SecurityRequirement(name = ApiSecurityConfig.BEARER_AUTH)
public class ChatController {
    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;
    private final ChatSessionService sessions;
    private final ChatContextUsage contextUsage;
    private final ChatCompactionService compaction;
    private final String root;
    private final ChatRunService runs;
    private final ChatStream stream;
    private final ChatReadBudget reads;

    private final ChatModels models;
    private final ChatFiles files;

    public ChatController(ChatSessionService sessions, ChatRunService runs, ChatStream stream, ChatReadBudget reads,
                          ChatModels models, ChatFiles files, ChatContextUsage contextUsage,
                          ChatCompactionService compaction, @Value(ChatRoutes.ROOT) String root) {
        this.compaction = compaction;
        this.root = root;
        this.contextUsage = contextUsage;
        this.models = models;
        this.files = files;
        this.sessions = sessions;
        this.runs = runs;
        this.stream = stream;
        this.reads = reads;
    }

    @PostMapping(value = "/sessions", produces = JSON, consumes = JSON)
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiResponse<SessionItem>> create(@AuthenticationPrincipal Jwt actor,
            @RequestBody(required = false) CreateSession request, HttpServletResponse response) {
        return result(HttpStatus.CREATED, sessions.create(owner(actor), request == null ? null : request.title()), response);
    }

    @GetMapping(value = "/sessions", produces = JSON)
    public ResponseEntity<ApiResponse<SessionPage>> sessions(@AuthenticationPrincipal Jwt actor,
            @RequestParam(required = false) LocalDateTime beforeUpdatedAt,
            @RequestParam(required = false) String beforeId, @RequestParam(defaultValue = "20") int size,
            HttpServletResponse response) {
        return result(HttpStatus.OK, reads.read(() -> sessions.list(owner(actor), beforeUpdatedAt, beforeId, size)), response);
    }

    @PostMapping(value = "/sessions/{id}/rename", produces = JSON, consumes = JSON)
    public ResponseEntity<ApiResponse<SessionItem>> rename(@AuthenticationPrincipal Jwt actor, @PathVariable String id,
            @RequestBody RenameSession request, HttpServletResponse response) {
        return result(HttpStatus.OK, sessions.rename(owner(actor), id, request.title()), response);
    }

    @PostMapping(value = "/sessions/{id}/delete", produces = JSON)
    public ResponseEntity<ApiResponse<Void>> delete(@AuthenticationPrincipal Jwt actor, @PathVariable String id,
            HttpServletResponse response) {
        sessions.hide(owner(actor), id);
        return result(HttpStatus.OK, null, response);
    }

    @GetMapping(value = "/sessions/{id}/messages", produces = JSON)
    public ResponseEntity<ApiResponse<HistoryResult>> history(@AuthenticationPrincipal Jwt actor, @PathVariable String id,
            @RequestParam(required = false) Long beforeMessageSeq, @RequestParam(defaultValue = "20") int size,
            HttpServletResponse response) {
        return result(HttpStatus.OK, new HistoryResult(reads.read(() -> sessions.history(owner(actor), id, beforeMessageSeq, size))), response);
    }

    @GetMapping(value = "/sessions/{id}/context", params = "!jobId", produces = JSON)
    public ResponseEntity<ApiResponse<ChatContextUsage.Details>> context(@AuthenticationPrincipal Jwt actor,
            @PathVariable String id, @RequestParam(defaultValue = "default") String modelId,
            HttpServletResponse response) {
        return result(HttpStatus.OK, reads.read(() -> contextUsage.inspect(owner(actor), id, modelId)), response);
    }

    @GetMapping(value = "/sessions/{id}/context", params = "jobId", produces = JSON)
    public ResponseEntity<ApiResponse<Status>> compactionStatus(@AuthenticationPrincipal Jwt actor,
            @PathVariable String id, @RequestParam(required = false) String jobId, HttpServletResponse response) {
        return result(HttpStatus.OK, reads.read(() -> compaction.status(owner(actor), id, jobId)), response);
    }

    @Schema(requiredProperties = {"clientRequestId", "modelId", "modelVersion"})
    public record Compact(String clientRequestId, String modelId, String modelVersion, Boolean allowProviderChange) {}
    public record CompactionAccepted(String jobId, String statusUrl) {}

    @PostMapping(value = "/sessions/{id}/compact", produces = JSON, consumes = JSON)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ResponseEntity<ApiResponse<CompactionAccepted>> compact(@AuthenticationPrincipal Jwt actor,
            @PathVariable String id, @RequestBody Compact request, HttpServletResponse response) {
        String job = compaction.compact(owner(actor), actor.getExpiresAt(), id, request.clientRequestId(),
                request.modelId(), request.modelVersion(), Boolean.TRUE.equals(request.allowProviderChange()));
        String url = root + "/sessions/" + id + "/context?jobId=" + job;
        return result(HttpStatus.ACCEPTED, new CompactionAccepted(job, url), response);
    }

    @GetMapping(value = "/models", produces = JSON)
    public ResponseEntity<ApiResponse<List<ChatModels.Choice>>> models(
            @RequestParam(defaultValue = "false") boolean includeImage, HttpServletResponse response) {
        return result(HttpStatus.OK, models.list(includeImage), response);
    }

    @PostMapping(value = "/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = JSON)
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiResponse<ChatInputs.FileInfo>> upload(@AuthenticationPrincipal Jwt actor,
            @RequestParam MultipartFile file, HttpServletResponse response) throws java.io.IOException {
        try (var stream = file.getInputStream()) {
            return result(HttpStatus.CREATED, files.upload(owner(actor), file.getOriginalFilename(),
                    file.getContentType(), stream), response);
        }
    }

    @GetMapping(value = "/attachments/{id}/access", produces = JSON)
    public ResponseEntity<ApiResponse<PrivateObjects.Access>> access(@AuthenticationPrincipal Jwt actor,
            @PathVariable String id, @RequestParam String purpose, HttpServletResponse response) {
        return result(HttpStatus.OK, files.access(owner(actor), id, purpose), response);
    }

    @Retention(RetentionPolicy.RUNTIME)
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "202",
                    description = "首次受理", useReturnTypeSchema = true),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200",
                    description = "同键同参重放", useReturnTypeSchema = true),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400",
                    description = "参数、模型版本、外发授权或输入不满足要求。MODEL_CHANGED 时刷新模型，CONFIRM_PROVIDER 时需用户确认",
                    content = @Content(schema = @Schema(implementation = ApiFailureSchema.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401",
                    description = "UNAUTHENTICATED，需要有效的 Bearer 令牌",
                    content = @Content(schema = @Schema(implementation = ApiFailureSchema.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404",
                    description = "NOT_FOUND，会话或任务不存在或不可见",
                    content = @Content(schema = @Schema(implementation = ApiFailureSchema.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409",
                    description = "KEY_CONFLICT，同键异参。SESSION_BUSY 或 RETRY_NOT_ALLOWED 表示当前状态不允许操作",
                    content = @Content(schema = @Schema(implementation = ApiFailureSchema.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "429",
                    description = "TOO_MANY_REQUESTS 表示账号限流，SYSTEM_BUSY 表示实例容量已满",
                    headers = @Header(name = "Retry-After", description = "等待秒数", schema = @Schema(type = "integer", example = "2")),
                    content = @Content(schema = @Schema(implementation = ApiFailureSchema.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "503",
                    description = "SERVICE_UNAVAILABLE，结果未知时用原键和原参数核对",
                    content = @Content(schema = @Schema(implementation = ApiFailureSchema.class)))
    })
    private @interface RunResponses {}

    @PostMapping(value = "/sessions/start", produces = JSON, consumes = JSON)
    @RunResponses
    public ResponseEntity<ApiResponse<SessionItem>> start(@AuthenticationPrincipal Jwt actor,
            @RequestBody Send request, HttpServletResponse response) {
        var value = runs.start(owner(actor), actor.getExpiresAt(), request.clientRequestId(), request.text(), request.options());
        return result(value.replayed() ? HttpStatus.OK : HttpStatus.ACCEPTED, value.session(), response);
    }

    @PostMapping(value = "/sessions/{id}/runs", produces = JSON, consumes = JSON)
    @RunResponses
    public ResponseEntity<ApiResponse<RunAccepted>> send(@AuthenticationPrincipal Jwt actor, @PathVariable String id,
            @RequestBody Send request, HttpServletResponse response) {
        return accepted(runs.send(owner(actor), actor.getExpiresAt(), id, request.clientRequestId(), request.text(), request.options()),
                response);
    }

    @GetMapping(value = "/runs/{id}", produces = JSON)
    public ResponseEntity<ApiResponse<RunResult>> state(@AuthenticationPrincipal Jwt actor, @PathVariable String id,
            HttpServletResponse response) {
        return result(HttpStatus.OK, new RunResult(runs.view(owner(actor), id)), response);
    }

    @GetMapping(value = "/runs/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "对话事件流",
                    content = @Content(mediaType = MediaType.TEXT_EVENT_STREAM_VALUE, schema = @Schema(type = "string"))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "204",
                    description = "已降级为快照，改查任务状态", content = @Content)
    })
    public ResponseEntity<SseEmitter> events(@AuthenticationPrincipal Jwt actor, @PathVariable String id,
            @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId, HttpServletResponse response) {
        SseEmitter emitter = stream.subscribe(owner(actor), id, actor.getExpiresAt(), lastEventId,
                response::isCommitted);
        if (emitter == null) {
            return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.TEXT_EVENT_STREAM)
                .header("X-Accel-Buffering", "no").body(emitter);
    }

    @PostMapping(value = "/runs/{id}/cancel", produces = JSON)
    public ResponseEntity<ApiResponse<RunResult>> cancel(@AuthenticationPrincipal Jwt actor, @PathVariable String id,
            HttpServletResponse response) {
        return result(HttpStatus.OK, new RunResult(runs.cancel(owner(actor), id)), response);
    }

    @PostMapping(value = "/runs/{id}/regenerate", produces = JSON, consumes = JSON)
    @RunResponses
    public ResponseEntity<ApiResponse<RunAccepted>> regenerate(@AuthenticationPrincipal Jwt actor, @PathVariable String id,
            @RequestBody Regenerate request, HttpServletResponse response) {
        if (request.attachmentIds() != null && !request.attachmentIds().isEmpty()) {
            throw new ChatFailure(ChatError.INVALID_INPUT);
        }
        return accepted(runs.regenerate(owner(actor), actor.getExpiresAt(), id, request.clientRequestId(),
                new Options(request.modelId(), request.modelVersion(), request.reasoningEffort(), List.of(),
                        Boolean.TRUE.equals(request.allowProviderChange()), ChatOutputType.requested(request.outputType()))), response);
    }

    @PostMapping(value = "/runs/{id}/continue", produces = JSON, consumes = JSON)
    @RunResponses
    public ResponseEntity<ApiResponse<RunAccepted>> continueReply(@AuthenticationPrincipal Jwt actor,
            @PathVariable String id, @RequestBody ContinueReply request, HttpServletResponse response) {
        var options = new Options(null, request.modelVersion(), null, List.of(),
                Boolean.TRUE.equals(request.allowProviderChange()), ChatOutputType.TEXT, true);
        return accepted(runs.regenerate(owner(actor), actor.getExpiresAt(), id, request.clientRequestId(), options), response);
    }

    @ExceptionHandler(ChatFailure.class)
    ResponseEntity<ApiResponse<Void>> error(ChatFailure failure, HttpServletResponse response) {
        ChatError reason = failure.error();
        ChatHttpError error = switch (reason) {
            case MODEL_CHANGED, CONFIRM_PROVIDER, PROVIDER_BLOCKED, ATTACHMENT_UNAVAILABLE, UNSUPPORTED_FILE,
                    CONTEXT_LIMIT -> new ChatHttpError(reason.code(), 400, "请核对模型、输入和附件");
            case INVALID_INPUT -> new ChatHttpError(reason.code(), 400, "请求参数无效");
            case NOT_FOUND -> new ChatHttpError(reason.code(), 404, "资源不存在");
            case SESSION_BUSY, KEY_CONFLICT, RETRY_NOT_ALLOWED -> new ChatHttpError(reason.code(), 409, "操作与当前状态冲突");
            case SYSTEM_BUSY -> new ChatHttpError(reason.code(), 429, "系统繁忙，请稍后重试");
            case TOO_MANY_REQUESTS -> new ChatHttpError(reason.code(), 429, "请求过多，请稍后重试");
            default -> new ChatHttpError(ChatError.DEPENDENCY_UNAVAILABLE.code(), 503, "服务暂时不可用");
        };
        var builder = ResponseEntity.status(error.status()).contentType(MediaType.APPLICATION_JSON)
                .cacheControl(CacheControl.noStore());
        if (error.status() == 429) {
            builder.header("Retry-After", "2");
        }
        return builder.body(ApiResponse.error(error, response.getHeader(ApiResponse.TRACE_HEADER)));
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<ApiResponse<Void>> unavailable(HttpServletResponse response) {
        return error(new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE), response);
    }

    private static String owner(Jwt actor) {
        return ChatIdentity.owner(actor.getClaimAsString("iss"), actor.getSubject());
    }

    private static ResponseEntity<ApiResponse<RunAccepted>> accepted(Accepted value, HttpServletResponse response) {
        return result(value.replayed() ? HttpStatus.OK : HttpStatus.ACCEPTED,
                new RunAccepted(value.runId(), value.status().code(), value.userMessageId(), value.assistantMessageId()),
                response);
    }

    private static <T> ResponseEntity<ApiResponse<T>> result(HttpStatus status, T data, HttpServletResponse response) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(data, response.getHeader(ApiResponse.TRACE_HEADER)));
    }

    public record CreateSession(String title) {}

    @Schema(requiredProperties = "title")
    public record RenameSession(@Schema(description = "非空白，最多 120 个 Unicode 码点") String title) {}

    @Schema(requiredProperties = {"text", "clientRequestId"}, description = "纯附件时 text 传空字符串。指定模型时同时传 modelId 和 modelVersion。")
    public record Send(String text, String clientRequestId, String modelId, String modelVersion,
                       String reasoningEffort, List<String> attachmentIds, Boolean allowProviderChange, String outputType) {
        Options options() {
            return new Options(modelId, modelVersion, reasoningEffort, attachmentIds, Boolean.TRUE.equals(allowProviderChange),
                    ChatOutputType.requested(outputType));
        }
    }

    @Schema(requiredProperties = "clientRequestId")
    public record ContinueReply(String clientRequestId, Boolean allowProviderChange,
            @Schema(description = "可选的目标版本校验，版本不符返回 400 MODEL_CHANGED，不能用来切换模型")
            String modelVersion) {}

    @Schema(requiredProperties = "clientRequestId", description = "复用原问题与附件。修改模型时同时传 modelId 和 modelVersion。")
    public record Regenerate(String clientRequestId, String modelId, String modelVersion,
                             String reasoningEffort, Boolean allowProviderChange, String outputType,
                             @Schema(hidden = true) List<String> attachmentIds) {}

    public record RunAccepted(String runId, String status, String userMessageId, String assistantMessageId) {}

    public record RunResult(String runId, String assistantMessageId, String status, String deliveryMode,
                            String text, long snapshotSeq, String errorCode, String modelId, String modelName,
                            String provider, String reasoningEffort, String outputType,
                            List<ChatInputs.FileInfo> attachments, Usage usage) {
        RunResult(View view) {
            this(view.runId(), view.assistantMessageId(), view.status().code(), view.deliveryMode().code(),
                    view.text(), view.snapshotSeq(), view.errorCode(), view.modelId(), view.modelName(),
                    view.provider(), view.effort(), view.outputType().code(), view.attachments(), view.usage());
        }
    }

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

    private record ChatHttpError(String code, int status, String message) implements ErrorCode {}
}
