package com.example.platform.framework.security;

import com.example.platform.common.web.ApiError;
import com.example.platform.common.web.ApiResponse;
import com.example.platform.framework.logging.ApiResultLoggingAdvice;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public final class BearerErrorHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final BearerTokenAuthenticationEntryPoint challenge = new BearerTokenAuthenticationEntryPoint();
    private final BearerTokenAccessDeniedHandler denied = new BearerTokenAccessDeniedHandler();
    private final ObjectMapper json;

    public BearerErrorHandler(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException error)
            throws IOException {
        if (error instanceof AuthenticationServiceException) {
            response.setStatus(ApiError.SERVICE_UNAVAILABLE.status());
            write(request, response, ApiError.SERVICE_UNAVAILABLE);
            return;
        }
        challenge.commence(request, response, error);
        write(request, response, ApiError.UNAUTHENTICATED);
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException error)
            throws IOException {
        denied.handle(request, response, error);
        write(request, response, ApiError.FORBIDDEN);
    }

    private void write(HttpServletRequest request, HttpServletResponse response, ApiError error) throws IOException {
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        var body = ApiResponse.error(error, response.getHeader(ApiResponse.TRACE_HEADER));
        ApiResultLoggingAdvice.record(request, body);
        json.writeValue(response.getOutputStream(), body);
    }
}
