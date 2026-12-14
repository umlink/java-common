package com.example.platform.framework.logging;

import com.example.platform.common.web.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/** Carries the published result code to the access log without buffering response bodies. */
@ControllerAdvice
public class ApiResultLoggingAdvice implements ResponseBodyAdvice<Object> {
    public static final String RESULT_CODE_ATTRIBUTE = ApiResultLoggingAdvice.class.getName() + ".code";

    public static void record(HttpServletRequest request, ApiResponse<?> result) {
        request.setAttribute(RESULT_CODE_ATTRIBUTE, result.getCode());
    }

    @Override
    public boolean supports(MethodParameter method, Class<? extends HttpMessageConverter<?>> converter) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter method, MediaType mediaType,
                                  Class<? extends HttpMessageConverter<?>> converter,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        if (body instanceof ApiResponse<?> result && request instanceof ServletServerHttpRequest servlet) {
            record(servlet.getServletRequest(), result);
        }
        return body;
    }
}
