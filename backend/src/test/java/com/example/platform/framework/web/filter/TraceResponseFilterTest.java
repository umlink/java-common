package com.example.platform.framework.web.filter;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.example.platform.common.web.ApiResponse;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.AsyncEvent;
import java.io.IOException;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

class TraceResponseFilterTest {
    @ParameterizedTest
    @ValueSource(strings = {"completed", "timeout", "disconnected", "error", "streamWrite", "earlyIo"})
    void logsOnceAfterAsyncCompletionWithElapsedTimeAndTrace(String reason) throws Exception {
        var logger = (Logger) LoggerFactory.getLogger(TraceResponseFilter.class);
        var events = new ListAppender<ILoggingEvent>() {
            @Override
            protected void append(ILoggingEvent event) {
                event.prepareForDeferredProcessing();
                super.append(event);
            }
        };
        events.start();
        logger.addAppender(events);
        var previousContext = MDC.getCopyOfContextMap();
        try {
            var request = new MockHttpServletRequest("GET", "/api/chat/h5/runs/fixture/events");
            var response = new MockHttpServletResponse();
            request.setAsyncSupported(true);
            var filter = new TraceResponseFilter(new StaticListableBeanFactory().getBeanProvider(Tracer.class));
            filter.doFilter(request, response, (req, res) -> {
                req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/chat/h5/runs/{id}/events");
                if ("completed".equals(reason)) req.startAsync();
                else req.startAsync(req, res);
            });
            assertThat(events.list).isEmpty();
            var context = (MockAsyncContext) request.getAsyncContext();
            assertThat(context.getListeners()).hasSize(1);
            var listener = context.getListeners().getFirst();
            var termination = new AsyncEvent(context);
            Thread.sleep(30);
            switch (reason) {
                case "timeout" -> {
                    listener.onTimeout(termination);
                    listener.onError(new AsyncEvent(context, new IOException("Broken pipe")));
                }
                case "disconnected" -> listener.onError(new AsyncEvent(context, new IOException("Broken pipe")));
                case "streamWrite", "earlyIo" -> {
                    response.setContentType("text/event-stream;charset=UTF-8");
                    response.setCommitted("streamWrite".equals(reason));
                    listener.onError(new AsyncEvent(context, new IOException("socket closed")));
                }
                case "error" -> listener.onError(new AsyncEvent(context, new IllegalStateException("fixture")));
                default -> { }
            }
            assertThat(events.list).isEmpty();

            MDC.put("traceId", "callback-context");
            context.complete();
            listener.onComplete(termination);
            assertThat(MDC.get("traceId")).isEqualTo("callback-context");
            String expected = switch (reason) {
                case "streamWrite" -> "disconnected";
                case "earlyIo" -> "error";
                default -> reason;
            };
            assertThat(events.list).singleElement().satisfies(event -> {
                assertThat(event.getFormattedMessage()).isEqualTo("HTTP request completed");
                assertThat(event.getMDCPropertyMap().get("traceId"))
                        .isEqualTo(response.getHeader(ApiResponse.TRACE_HEADER)).matches("[0-9a-f]{32}");
                Map<String, Object> fields = event.getKeyValuePairs().stream()
                        .collect(Collectors.toMap(field -> field.key, field -> field.value));
                assertThat(fields).containsEntry("route", "/api/chat/h5/runs/{id}/events")
                        .containsEntry("status", 200).containsEntry("endReason", expected);
                assertThat((Long) fields.get("elapsedMs")).isGreaterThanOrEqualTo(30L);
            });
        } finally {
            if (previousContext == null) MDC.clear();
            else MDC.setContextMap(previousContext);
            logger.detachAppender(events);
            events.stop();
        }
    }
}
