package com.example.platform.h5.controller.chat;

import static com.example.platform.h5.controller.chat.ChatHttp.JSON;
import static com.example.platform.h5.controller.chat.ChatHttp.owner;
import static com.example.platform.h5.controller.chat.ChatHttp.result;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatInputs;
import com.example.platform.chat.service.file.ChatFiles;
import com.example.platform.common.web.ApiResponse;
import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.h5.controller.ChatRoutes;
import com.example.platform.h5.controller.chat.ChatApiDocs.ChatErrors;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@Profile(ChatSettings.PROFILE)
@RequestMapping(ChatRoutes.ROOT)
@SecurityRequirement(name = ApiSecurityConfig.BEARER_AUTH)
public class H5ChatFileController {
    private final ChatFiles files;

    public H5ChatFileController(ChatFiles files) {
        this.files = files;
    }

    @PostMapping(value = "/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = JSON)
    @ResponseStatus(HttpStatus.CREATED)
    @ChatErrors({ChatError.UNSUPPORTED_FILE, ChatError.TOO_MANY_REQUESTS, ChatError.SYSTEM_BUSY})
    public ResponseEntity<ApiResponse<ChatInputs.FileInfo>> upload(@AuthenticationPrincipal Jwt actor,
            @RequestParam MultipartFile file, HttpServletResponse response) throws java.io.IOException {
        try (var stream = file.getInputStream()) {
            return result(HttpStatus.CREATED, files.upload(owner(actor), file.getOriginalFilename(),
                    file.getContentType(), stream), response);
        }
    }

    @GetMapping(value = "/attachments/{id}/access", produces = JSON)
    @ChatErrors(ChatError.NOT_FOUND)
    public ResponseEntity<ApiResponse<ChatInputs.Access>> access(@AuthenticationPrincipal Jwt actor,
            @PathVariable String id, @RequestParam String purpose, HttpServletResponse response) {
        return result(HttpStatus.OK, files.access(owner(actor), id, purpose), response);
    }
}
