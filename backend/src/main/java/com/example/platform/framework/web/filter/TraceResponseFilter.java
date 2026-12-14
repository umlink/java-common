package com.example.platform.framework.web.filter;

import com.example.platform.common.web.ApiResponse;
import com.example.platform.framework.logging.ApiResultLoggingAdvice;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.http.MediaType;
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
import org.springframework.web.util.DisconnectedClientHelper;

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
            filterAndLog(request, response, chain, span.context().traceId(), span.context().spanId());
            return;
        }

        // Observation can be disabled per endpoint. Keep a local correlation ID without exporting a span.
        String previous = MDC.get(MDC_TRACE_ID);
        String traceId = UUID.randomUUID().toString().replace("-", "");
        MDC.put(MDC_TRACE_ID, traceId);
        try {
            filterAndLog(request, response, chain, traceId, null);
        } finally {
            if (previous == null) {
                MDC.remove(MDC_TRACE_ID);
            } else {
                MDC.put(MDC_TRACE_ID, previous);
            }
        }
    }

    private void filterAndLog(HttpServletRequest request, HttpServletResponse response, FilterChain chain,
                              String traceId, String spanId) throws IOException, ServletException {
        response.setHeader(ApiResponse.TRACE_HEADER, traceId);
        long start = System.nanoTime();
        var wrapped = new AccessLogRequest(request, response, traceId, spanId, start);
        try {
            chain.doFilter(wrapped, response);
        } finally {
            if (!wrapped.listening) writeLog(request, response, start, null);
        }
    }

    private static void writeLog(HttpServletRequest request, HttpServletResponse response, long start, String endReason) {
        Object route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        LoggingEventBuilder event = log.atInfo()
                .addKeyValue("method", request.getMethod())
                .addKeyValue("route", route == null ? "unmatched" : route)
                .addKeyValue("status", response.getStatus())
                .addKeyValue("elapsedMs", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
        Object code = request.getAttribute(ApiResultLoggingAdvice.RESULT_CODE_ATTRIBUTE);
        if (code != null) event.addKeyValue("code", code);
        if (endReason != null) event.addKeyValue("endReason", endReason);
        event.log("HTTP request completed");
    }

    private static final class AccessLogRequest extends HttpServletRequestWrapper implements AsyncListener {
        private final HttpServletResponse response;
        private final String traceId;
        private final String spanId;
        private final long start;
        private final AtomicReference<String> reason = new AtomicReference<>("completed");
        private final AtomicBoolean logged = new AtomicBoolean();
        private boolean listening;

        AccessLogRequest(HttpServletRequest request, HttpServletResponse response, String traceId, String spanId, long start) {
            super(request);
            this.response = response;
            this.traceId = traceId;
            this.spanId = spanId;
            this.start = start;
        }

        @Override
        public AsyncContext startAsync() {
            return listen(super.startAsync());
        }

        @Override
        public AsyncContext startAsync(ServletRequest request, ServletResponse response) {
            return listen(super.startAsync(request, response));
        }

        private AsyncContext listen(AsyncContext context) {
            // Register before an application can complete or dispatch the async cycle.
            if (!listening) {
                context.addListener(this);
                listening = true;
            }
            return context;
        }
        @Override
        public void onComplete(AsyncEvent event) {
            if (!logged.compareAndSet(false, true)) return;
            var previous = MDC.getCopyOfContextMap();
            try {
                MDC.put(MDC_TRACE_ID, traceId);
                if (spanId == null) MDC.remove("spanId");
                else MDC.put("spanId", spanId);
                writeLog(this, response, start, reason.get());
            } finally {
                if (previous == null) MDC.clear();
                else MDC.setContextMap(previous);
            }
        }

        @Override
        public void onTimeout(AsyncEvent event) {
            reason.compareAndSet("completed", "timeout");
        }

        @Override
        public void onError(AsyncEvent event) {
            Throwable error = event.getThrowable();
            // Tomcat can report the raw socket write failure before wrapping it in ClientAbortException.
            String contentType = response.getContentType();
            boolean streamWriteFailed = error instanceof IOException && response.isCommitted()
                    && contentType != null && contentType.startsWith(MediaType.TEXT_EVENT_STREAM_VALUE);
            boolean disconnected = streamWriteFailed
                    || (error != null && DisconnectedClientHelper.isClientDisconnectedException(error));
            reason.compareAndSet("completed", disconnected ? "disconnected" : "error");
        }

        @Override
        public void onStartAsync(AsyncEvent event) {
            event.getAsyncContext().addListener(this);
        }
    }
}
