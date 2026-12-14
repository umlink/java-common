package com.example.platform.admin.controller;

import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatInputs.Model;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.service.model.ChatModels;
import com.example.platform.common.web.ApiError;
import com.example.platform.common.web.ApiPaths;
import com.example.platform.common.web.ApiResponse;
import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.framework.web.ApiErrors;
import com.example.platform.framework.web.HttpReplies;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("chat & (agent | h5-auth)")
@RequestMapping(ChatModelController.ROOT)
@SecurityRequirement(name = ApiSecurityConfig.BEARER_AUTH)
@ApiErrors(ApiError.FORBIDDEN)
public class ChatModelController {
    public static final String ROOT = ApiPaths.ROOT + "/${platform.api.modules.chat:chat}/admin/models";
    private final ChatModels models;

    public ChatModelController(ChatModels models) { this.models = models; }

    public record Registered(String id, String displayName, boolean images, boolean textFiles,
                             String efforts, boolean enabled, String outputType) {
        Registered(Model model) {
            this(model.id(), model.displayName(), model.images(), model.textFiles(), model.efforts(),
                    model.enabled(), model.outputType().code());
        }
    }

    @GetMapping
    public ApiResponse<List<Registered>> list(HttpServletResponse response) {
        return HttpReplies.success(models.registrations().stream().map(Registered::new).toList(), response);
    }

    @Schema(requiredProperties = {"displayName", "reasoningEfforts"})
    public record Registration(String displayName, boolean supportsMultimodal, boolean textFiles,
                               List<String> reasoningEfforts, boolean enabled, String outputType) {}

    // Existing deployment scripts still register models via PUT.
    @RequestMapping(path = "/{id}", method = {RequestMethod.POST, RequestMethod.PUT},
            consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Void> save(@PathVariable String id, @RequestBody Registration body, HttpServletResponse response) {
        models.register(id, body.displayName(), body.supportsMultimodal(), body.textFiles(),
                body.reasoningEfforts(), body.enabled(), ChatOutputType.requested(body.outputType()));
        return HttpReplies.success(null, response);
    }

    @ExceptionHandler(ChatFailure.class)
    ResponseEntity<ApiResponse<Void>> invalid(HttpServletResponse response) {
        return ResponseEntity.badRequest().body(HttpReplies.error(ApiError.VALIDATION_FAILED, response));
    }
}
