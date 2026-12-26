package com.example.platform.framework.web.advice;

import com.example.platform.common.web.ApiError;
import com.example.platform.common.web.ApiResponse;
import com.example.platform.framework.web.HttpReplies;
import jakarta.servlet.http.HttpServletResponse;
import java.sql.SQLTransientConnectionException;
import java.util.Arrays;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice(annotations = RestController.class)
public class ApiExceptionAdvice extends ResponseEntityExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionAdvice.class);
    private static final int MAX_TRACE_FRAMES = 12;

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        HttpServletResponse response = ((ServletWebRequest) request).getResponse();
        if (response == null || response.isCommitted()) {
            return null;
        }
        ApiError error = switch (status.value()) {
            case 400 -> ApiError.VALIDATION_FAILED;
            case 404 -> ApiError.NOT_FOUND;
            case 405 -> ApiError.METHOD_NOT_ALLOWED;
            case 406 -> ApiError.NOT_ACCEPTABLE;
            case 413 -> ApiError.PAYLOAD_TOO_LARGE;
            case 415 -> ApiError.UNSUPPORTED_MEDIA_TYPE;
            case 503 -> ApiError.SERVICE_UNAVAILABLE;
            default -> status.is4xxClientError() ? ApiError.REQUEST_REJECTED : ApiError.INTERNAL_ERROR;
        };
        if (status.is5xxServerError()) {
            logFailure("MVC request failed", ex);
        }
        String message = error.message();
        if (ex instanceof MissingRequestHeaderException missing && !missing.isMissingAfterConversion()) {
            message = "缺少请求头 " + missing.getHeaderName();
        }
        return new ResponseEntity<>(HttpReplies.error(error, message, response),
                headers, status);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> unexpected(Exception error, HttpServletResponse response) throws Exception {
        // The stream or file already owns the body once the response has been committed.
        if (response.isCommitted() || error instanceof AuthenticationException || error instanceof AccessDeniedException) {
            throw error;
        }
        // Only failure to start the transaction is known to precede all business writes.
        if (error instanceof CannotCreateTransactionException failure
                && failure.contains(SQLTransientConnectionException.class)) {
            log.warn("Database connection unavailable at transaction start");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(HttpReplies.error(ApiError.SERVICE_UNAVAILABLE, response));
        }
        logFailure("Business request failed", error);
        return ResponseEntity.internalServerError().body(HttpReplies.error(ApiError.INTERNAL_ERROR, response));
    }

    private static void logFailure(String event, Exception error) {
        // Messages from the wrapper and its causes can include SQL, credentials or request content.
        Throwable cause = NestedExceptionUtils.getMostSpecificCause(error);
        String stack = Arrays.stream(cause.getStackTrace()).limit(MAX_TRACE_FRAMES)
                .map(frame -> "at " + frame).collect(Collectors.joining("\n"));
        log.atError().addKeyValue("error.type", cause.getClass().getName())
                .addKeyValue("error.stack_trace", stack)
                .log("{} ({})", event, error.getClass().getName());
    }
}
