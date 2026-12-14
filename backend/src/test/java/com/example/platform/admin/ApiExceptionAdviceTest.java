package com.example.platform.admin;

import com.example.platform.framework.web.advice.ApiExceptionAdvice;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ApiExceptionAdviceTest {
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
