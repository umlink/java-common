package com.example.platform.framework.web.advice;

import com.example.platform.common.web.ApiError;
import com.example.platform.common.web.ApiPaths;
import com.example.platform.common.web.ApiResponse;
import com.example.platform.framework.web.HttpReplies;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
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
    public void notAcceptable(HttpMediaTypeNotAcceptableException error, HttpServletRequest request,
                              HttpServletResponse response) throws HttpMediaTypeNotAcceptableException {
        if (!isApiRequest(request)) {
            throw error;
        }
        // Even ResponseEntity<Void> makes MVC negotiate the rejected Accept header again.
        response.setStatus(error.getStatusCode().value());
        error.getHeaders().forEach((name, values) -> values.forEach(value -> response.addHeader(name, value)));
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
                .body(HttpReplies.error(ApiError.METHOD_NOT_ALLOWED, response));
    }

    private boolean isApiRequest(HttpServletRequest request) {
        return ServletRequestPathUtils.getParsedRequestPath(request).pathWithinApplication().value().startsWith(prefix);
    }
}
