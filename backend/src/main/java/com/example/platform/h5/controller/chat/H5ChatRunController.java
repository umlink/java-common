package com.example.platform.h5.controller.chat;

import static com.example.platform.h5.controller.chat.ChatHttp.JSON;
import static com.example.platform.h5.controller.chat.ChatHttp.owner;
import static com.example.platform.h5.controller.chat.ChatHttp.result;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatInputs;
import com.example.platform.chat.domain.ChatInputs.Options;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.domain.ChatState.Accepted;
import com.example.platform.chat.domain.ChatState.SessionItem;
import com.example.platform.chat.domain.ChatState.Usage;
import com.example.platform.chat.domain.ChatState.View;
import com.example.platform.chat.service.model.ChatModels;
import com.example.platform.chat.service.run.ChatRunService;
import com.example.platform.common.web.ApiResponse;
import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.h5.controller.ChatRoutes;
import com.example.platform.h5.controller.chat.ChatApiDocs.ChatErrors;
import com.example.platform.h5.controller.chat.ChatApiDocs.RunResponses;
import com.example.platform.h5.controller.chat.ChatApiDocs.StreamResponses;
import com.example.platform.h5.stream.ChatStream;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@Profile(ChatSettings.PROFILE)
@RequestMapping(ChatRoutes.ROOT)
@SecurityRequirement(name = ApiSecurityConfig.BEARER_AUTH)
public class H5ChatRunController {
    private final ChatRunService runs;
    private final ChatStream stream;
    private final ChatModels models;

    public H5ChatRunController(ChatRunService runs,
            ChatStream stream,
            ChatModels models) {
        this.runs = runs;
        this.stream = stream;
        this.models = models;
    }

    @GetMapping(value = "/models", produces = JSON)
    public ResponseEntity<ApiResponse<List<ChatModels.Choice>>> models(
            @RequestParam(defaultValue = "false") boolean includeImage, HttpServletResponse response) {
        return result(HttpStatus.OK, models.list(includeImage), response);
    }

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
    @ChatErrors({ChatError.NOT_FOUND, ChatError.SYSTEM_BUSY})
    public ResponseEntity<ApiResponse<RunResult>> state(@AuthenticationPrincipal Jwt actor, @PathVariable String id,
            HttpServletResponse response) {
        return result(HttpStatus.OK, new RunResult(runs.view(owner(actor), id)), response);
    }

    @GetMapping(value = "/runs/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @StreamResponses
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
    @ChatErrors(ChatError.NOT_FOUND)
    public ResponseEntity<ApiResponse<RunResult>> cancel(@AuthenticationPrincipal Jwt actor, @PathVariable String id,
            HttpServletResponse response) {
        return result(HttpStatus.OK, new RunResult(runs.cancel(owner(actor), id)), response);
    }

    @PostMapping(value = "/runs/{id}/regenerate", produces = JSON, consumes = JSON)
    @RunResponses(retry = true)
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
    @RunResponses(retry = true)
    public ResponseEntity<ApiResponse<RunAccepted>> continueReply(@AuthenticationPrincipal Jwt actor,
            @PathVariable String id, @RequestBody ContinueReply request, HttpServletResponse response) {
        var options = new Options(null, request.modelVersion(), null, List.of(),
                Boolean.TRUE.equals(request.allowProviderChange()), ChatOutputType.TEXT, true);
        return accepted(runs.regenerate(owner(actor), actor.getExpiresAt(), id, request.clientRequestId(), options), response);
    }

    private static ResponseEntity<ApiResponse<RunAccepted>> accepted(Accepted value, HttpServletResponse response) {
        return result(value.replayed() ? HttpStatus.OK : HttpStatus.ACCEPTED,
                new RunAccepted(value.runId(), value.status().code(), value.userMessageId(), value.assistantMessageId()),
                response);
    }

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
}
