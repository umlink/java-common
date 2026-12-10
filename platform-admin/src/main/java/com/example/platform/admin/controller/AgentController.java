package com.example.platform.admin.controller;

import com.example.platform.admin.dto.request.CreateAgentRequest;
import com.example.platform.admin.dto.response.CreatedAgent;
import com.example.platform.agent.AgentModule;
import com.example.platform.agent.domain.AgentName;
import com.example.platform.agent.service.management.AgentCreationService;
import com.example.platform.common.web.ApiError;
import com.example.platform.common.web.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.accept.HeaderContentNegotiationStrategy;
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
public class AgentController {
    private static final HeaderContentNegotiationStrategy ACCEPT_HEADER = new HeaderContentNegotiationStrategy();
    private final AgentCreationService service;

    public AgentController(AgentCreationService service) {
        this.service = service;
    }

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<CreatedAgent> create(@RequestHeader("Idempotency-Key") String key,
                                            @RequestBody CreateAgentRequest request, @AuthenticationPrincipal Jwt actor,
                                            NativeWebRequest webRequest, HttpServletResponse response)
            throws HttpMediaTypeNotAcceptableException {
        requireJsonAccepted(webRequest);
        String id = service.create(actor.getClaimAsString("iss"), actor.getSubject(), key, new AgentName(request.name()));
        return ApiResponse.success(new CreatedAgent(id), response.getHeader(ApiResponse.TRACE_HEADER));
    }

    private static void requireJsonAccepted(NativeWebRequest request) throws HttpMediaTypeNotAcceptableException {
        // Spring's mapping checks media type compatibility. A more specific q=0 still excludes JSON.
        MediaType best = null;
        for (MediaType range : ACCEPT_HEADER.resolveMediaTypes(request)) {
            if (!range.includes(MediaType.APPLICATION_JSON)) {
                continue;
            }
            MediaType mediaRange = range.removeQualityValue();
            if (best == null || mediaRange.isMoreSpecific(best.removeQualityValue())
                    || (mediaRange.equals(best.removeQualityValue()) && range.getQualityValue() > best.getQualityValue())) {
                best = range;
            }
        }
        if (best == null || best.getQualityValue() == 0.0) {
            throw new HttpMediaTypeNotAcceptableException(List.of(MediaType.APPLICATION_JSON));
        }
    }

    @ExceptionHandler({AgentName.InvalidAgentName.class, AgentCreationService.InvalidKey.class})
    public ResponseEntity<ApiResponse<Void>> invalidInput(IllegalArgumentException error, HttpServletResponse response) {
        return ResponseEntity.status(ApiError.VALIDATION_FAILED.status()).body(ApiResponse.error(
                ApiError.VALIDATION_FAILED, error.getMessage(), response.getHeader(ApiResponse.TRACE_HEADER)));
    }

    @ExceptionHandler(AgentCreationService.KeyReused.class)
    public ResponseEntity<ApiResponse<Void>> keyConflict(HttpServletResponse response) {
        return ResponseEntity.status(ApiError.IDEMPOTENCY_KEY_REUSED.status()).body(ApiResponse.error(
                ApiError.IDEMPOTENCY_KEY_REUSED, response.getHeader(ApiResponse.TRACE_HEADER)));
    }
}
