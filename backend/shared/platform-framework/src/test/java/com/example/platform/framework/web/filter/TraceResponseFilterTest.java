package com.example.platform.framework.web.filter;

import io.micrometer.tracing.Tracer;
import java.io.IOException;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@ExtendWith(OutputCaptureExtension.class)
class TraceResponseFilterTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void abortPreservesTheExceptionAndOnlyLogsCommittedStatus(boolean committed, CapturedOutput output) {
        var filter = new TraceResponseFilter(new DefaultListableBeanFactory().getBeanProvider(Tracer.class));
        var request = new MockHttpServletRequest("GET", "/api/example");
        var response = new MockHttpServletResponse();
        var failure = new IOException("private failure detail");
        String previous = MDC.get("traceId");
        var thrown = assertThrows(IOException.class, () -> filter.doFilter(request, response, (req, res) -> {
            if (committed) {
                response.setStatus(206);
                res.flushBuffer();
            }
            throw failure;
        }));
        assertThat(thrown).isSameAs(failure);
        assertThat(response.isCommitted()).isEqualTo(committed);
        assertThat(MDC.get("traceId")).isEqualTo(previous);
        assertThat(output.getAll()).contains("HTTP request aborted", "java.io.IOException")
                .doesNotContain("HTTP request completed", "private failure detail");
        if (committed) {
            assertThat(output.getAll()).contains("206");
        } else {
            assertThat(output.getAll()).doesNotContain("status");
        }
    }
}
