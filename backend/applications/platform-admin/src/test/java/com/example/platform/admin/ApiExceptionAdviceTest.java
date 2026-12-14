package com.example.platform.admin;

import com.example.platform.framework.web.advice.ApiExceptionAdvice;

import java.io.IOException;
import java.sql.SQLTransientConnectionException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ApiExceptionAdviceTest {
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
