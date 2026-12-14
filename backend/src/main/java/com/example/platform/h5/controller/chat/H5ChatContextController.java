package com.example.platform.h5.controller.chat;

import static com.example.platform.h5.controller.chat.ChatHttp.JSON;
import static com.example.platform.h5.controller.chat.ChatHttp.owner;
import static com.example.platform.h5.controller.chat.ChatHttp.result;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatCompaction.Status;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.service.ChatReadBudget;
import com.example.platform.chat.service.context.ChatCompactionService;
import com.example.platform.chat.service.context.ChatContextUsage;
import com.example.platform.common.web.ApiResponse;
import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.h5.controller.ChatRoutes;
import com.example.platform.h5.controller.chat.ChatApiDocs.ChatErrors;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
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
public class H5ChatContextController {
    private final ChatContextUsage contextUsage;
    private final ChatCompactionService compaction;
    private final ChatReadBudget reads;
    private final String root;

    public H5ChatContextController(ChatContextUsage contextUsage,
            ChatCompactionService compaction,
            ChatReadBudget reads,
            @Value(ChatRoutes.ROOT) String root) {
        this.contextUsage = contextUsage;
        this.compaction = compaction;
        this.reads = reads;
        this.root = root;
    }

    @GetMapping(value = "/sessions/{id}/context", params = "!jobId", produces = JSON)
    @ChatErrors({ChatError.NOT_FOUND, ChatError.MODEL_CHANGED, ChatError.SYSTEM_BUSY})
    public ResponseEntity<ApiResponse<ChatContextUsage.Details>> context(@AuthenticationPrincipal Jwt actor,
            @PathVariable String id, @RequestParam(defaultValue = "default") String modelId,
            HttpServletResponse response) {
        return result(HttpStatus.OK, reads.read(() -> contextUsage.inspect(owner(actor), id, modelId)), response);
    }

    @GetMapping(value = "/sessions/{id}/context", params = "jobId", produces = JSON)
    @ChatErrors({ChatError.NOT_FOUND, ChatError.SYSTEM_BUSY})
    public ResponseEntity<ApiResponse<Status>> compactionStatus(@AuthenticationPrincipal Jwt actor,
            @PathVariable String id, @RequestParam(required = false) String jobId, HttpServletResponse response) {
        return result(HttpStatus.OK, reads.read(() -> compaction.status(owner(actor), id, jobId)), response);
    }

    @Schema(requiredProperties = {"clientRequestId", "modelId", "modelVersion"})
    public record Compact(String clientRequestId, String modelId, String modelVersion, Boolean allowProviderChange) {}
    public record CompactionAccepted(String jobId, String statusUrl) {}

    @PostMapping(value = "/sessions/{id}/compact", produces = JSON, consumes = JSON)
    @ResponseStatus(HttpStatus.ACCEPTED)
    @ChatErrors({ChatError.NOT_FOUND, ChatError.MODEL_CHANGED, ChatError.PROVIDER_BLOCKED, ChatError.CONFIRM_PROVIDER,
            ChatError.KEY_CONFLICT, ChatError.SESSION_BUSY, ChatError.TOO_MANY_REQUESTS, ChatError.SYSTEM_BUSY})
    public ResponseEntity<ApiResponse<CompactionAccepted>> compact(@AuthenticationPrincipal Jwt actor,
            @PathVariable String id, @RequestBody Compact request, HttpServletResponse response) {
        String job = compaction.compact(owner(actor), actor.getExpiresAt(), id, request.clientRequestId(),
                request.modelId(), request.modelVersion(), Boolean.TRUE.equals(request.allowProviderChange()));
        String url = root + "/sessions/" + id + "/context?jobId=" + job;
        return result(HttpStatus.ACCEPTED, new CompactionAccepted(job, url), response);
    }
}
