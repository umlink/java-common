package com.example.platform.framework.web.advice;

import java.io.IOException;
import java.sql.SQLTransientConnectionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotWritableException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.web.context.request.ServletWebRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ApiExceptionAdviceTest {
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void mvcFailuresOmitBothWrapperAndCauseMessages(CapturedOutput output) {
        var request = new ServletWebRequest(new MockHttpServletRequest(), new MockHttpServletResponse());
        var error = new HttpMessageNotWritableException("private-body", new IOException("private-path"));
        new ApiExceptionAdvice().handleExceptionInternal(error, null, HttpHeaders.EMPTY,
                HttpStatus.INTERNAL_SERVER_ERROR, request);
        assertThat(output.getAll()).contains("MVC request failed", "java.io.IOException", "stack_trace")
                .doesNotContain("private-body", "private-path");
    }

    @Test
    void onlyTransientFailuresAtTransactionStartAreUnavailable() throws Exception {
        var advice = new ApiExceptionAdvice();
        var response = new MockHttpServletResponse();
        var timeout = new SQLTransientConnectionException("internal pool details");
        var unavailable = advice.unexpected(new CannotCreateTransactionException("begin", timeout), response);
        assertEquals(503, unavailable.getStatusCode().value());
        assertEquals("SERVICE_UNAVAILABLE", unavailable.getBody().getCode());
        assertEquals(500, advice.unexpected(new CannotCreateTransactionException("configuration"), response)
                .getStatusCode().value());
        assertEquals(500, advice.unexpected(new TransactionSystemException("commit", timeout), response)
                .getStatusCode().value());
    }

    @Test
    void committedDownloadPreservesItsBytesAndPropagatesWriteFailure() throws IOException {
        var response = new MockHttpServletResponse();
        response.setContentType("application/octet-stream");
        response.getOutputStream().write(42);
        response.flushBuffer();

        var advice = new ApiExceptionAdvice();
        var failure = new IOException("download interrupted");
        assertSame(failure, assertThrows(IOException.class, () -> advice.unexpected(failure, response)));
        assertEquals(1, response.getContentAsByteArray().length);
        assertEquals(42, response.getContentAsByteArray()[0]);
    }
}
