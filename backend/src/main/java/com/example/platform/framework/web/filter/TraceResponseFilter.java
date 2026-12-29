package com.example.platform.framework.web.filter;

import com.example.platform.common.web.ApiResponse;
import com.example.platform.framework.logging.ApiResultLoggingAdvice;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class TraceResponseFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(TraceResponseFilter.class);
    private static final String MDC_TRACE_ID = "traceId";
    private final Tracer tracer;

    public TraceResponseFilter(ObjectProvider<Tracer> tracer) {
        this.tracer = tracer.getIfAvailable();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws IOException, ServletException {
        Span span = tracer == null ? null : tracer.currentSpan();
        if (span != null && !span.context().traceId().isBlank()) {
            filterAndLog(request, response, chain, span.context().traceId());
            return;
        }

        // Observation can be disabled per endpoint. Keep a local correlation ID without exporting a span.
        String previous = MDC.get(MDC_TRACE_ID);
        String traceId = UUID.randomUUID().toString().replace("-", "");
        MDC.put(MDC_TRACE_ID, traceId);
        try {
            filterAndLog(request, response, chain, traceId);
        } finally {
            if (previous == null) {
                MDC.remove(MDC_TRACE_ID);
            } else {
                MDC.put(MDC_TRACE_ID, previous);
            }
        }
    }

    private void filterAndLog(HttpServletRequest request, HttpServletResponse response, FilterChain chain,
                              String traceId) throws IOException, ServletException {
        response.setHeader(ApiResponse.TRACE_HEADER, traceId);
        long start = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException | Error failure) {
            var event = requestEvent(log.atWarn(), request, start)
                    .addKeyValue("outcome", "aborted")
                    .addKeyValue("error.type", failure.getClass().getName());
            // The container can still replace the status until the response is committed.
            if (response.isCommitted()) {
                event.addKeyValue("status", response.getStatus());
            }
            event.log("HTTP request aborted");
            throw failure;
        }
        // The stream owns its final outcome and elapsed time after async dispatch starts.
        if (request.isAsyncStarted()) {
            return;
        }
        requestEvent(log.atInfo(), request, start)
                .addKeyValue("outcome", "completed")
                .addKeyValue("status", response.getStatus())
                .log("HTTP request completed");
    }

    private static LoggingEventBuilder requestEvent(LoggingEventBuilder event, HttpServletRequest request, long start) {
        Object route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        event.addKeyValue("method", request.getMethod())
                .addKeyValue("route", route == null ? "unmatched" : route)
                .addKeyValue("elapsedMs", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
        Object code = request.getAttribute(ApiResultLoggingAdvice.RESULT_CODE_ATTRIBUTE);
        if (code != null) {
            event.addKeyValue("code", code);
        }
        return event;
    }
}
