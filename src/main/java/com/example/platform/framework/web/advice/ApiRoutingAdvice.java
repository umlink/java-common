package com.example.platform.framework.web.advice;

import com.example.platform.common.web.ApiError;
import com.example.platform.common.web.ApiPaths;
import com.example.platform.common.web.ApiResponse;
import com.example.platform.framework.web.interceptor.JsonWriteNegotiation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.util.ServletRequestPathUtils;

/** Handles routing errors that can occur before MVC selects a controller. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ApiRoutingAdvice {
    private final String prefix;

    public ApiRoutingAdvice(@Value(ApiPaths.ROOT) String root) {
        this.prefix = root + "/";
    }

    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public ResponseEntity<Void> notAcceptable(HttpMediaTypeNotAcceptableException error,
                                              HttpServletRequest request) throws HttpMediaTypeNotAcceptableException {
        if (!isApiRequest(request)) {
            throw error;
        }
        // A JSON error body would fail the same negotiation. Keep the original status and headers.
        return ResponseEntity.status(error.getStatusCode()).headers(error.getHeaders()).build();
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> unsupportedMediaType(HttpMediaTypeNotSupportedException error,
            HttpServletRequest request, HttpServletResponse response)
            throws HttpMediaTypeNotSupportedException, HttpMediaTypeNotAcceptableException {
        if (!isApiRequest(request)) throw error;
        var result = ResponseEntity.status(error.getStatusCode()).headers(error.getHeaders());
        if (!JsonWriteNegotiation.acceptsJson(request)) return result.build();
        return result.contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.error(ApiError.UNSUPPORTED_MEDIA_TYPE, response.getHeader(ApiResponse.TRACE_HEADER)));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> methodNotAllowed(HttpRequestMethodNotSupportedException error,
                                                            HttpServletRequest request, HttpServletResponse response)
            throws HttpRequestMethodNotSupportedException {
        if (!isApiRequest(request)) {
            throw error;
        }
        return ResponseEntity.status(error.getStatusCode()).headers(error.getHeaders())
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.error(ApiError.METHOD_NOT_ALLOWED, response.getHeader(ApiResponse.TRACE_HEADER)));
    }

    private boolean isApiRequest(HttpServletRequest request) {
        return ServletRequestPathUtils.getParsedRequestPath(request).pathWithinApplication().value().startsWith(prefix);
    }
}
