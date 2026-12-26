package com.example.platform.framework.web;

import com.example.platform.common.web.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpEntity;
import org.springframework.http.MediaType;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.accept.HeaderContentNegotiationStrategy;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Select the UTF-8 JSON representation before invoking the use case. */
@Configuration(proxyBeanMethods = false)
public class JsonResponseNegotiation implements WebMvcConfigurer, HandlerInterceptor {
    private static final HeaderContentNegotiationStrategy ACCEPT_HEADER = new HeaderContentNegotiationStrategy();

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws HttpMediaTypeNotAcceptableException {
        if (handler instanceof HandlerMethod method && hasJsonEnvelope(method)) {
            requireAccepted(new ServletWebRequest(request));
            // Prevent MVC from selecting a different, unwritable charset after the transaction commits.
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        }
        return true;
    }

    public static boolean hasJsonEnvelope(HandlerMethod handler) {
        var type = ResolvableType.forMethodReturnType(handler.getMethod(), handler.getBeanType());
        if (HttpEntity.class.isAssignableFrom(type.toClass())) {
            type = type.as(HttpEntity.class).getGeneric(0);
        }
        return type.resolve() == ApiResponse.class;
    }

    public static void requireAccepted(NativeWebRequest request) throws HttpMediaTypeNotAcceptableException {
        // A specific exclusion such as application/json;q=0 takes precedence over a wildcard.
        MediaType bestRange = null;
        double quality = 0;
        for (MediaType range : ACCEPT_HEADER.resolveMediaTypes(request)) {
            if (!range.includes(MediaType.APPLICATION_JSON)
                    || range.getCharset() != null && !StandardCharsets.UTF_8.equals(range.getCharset())) {
                continue;
            }
            MediaType candidate = range.removeQualityValue();
            if (bestRange == null || candidate.isMoreSpecific(bestRange)
                    || (candidate.equals(bestRange) && range.getQualityValue() > quality)) {
                bestRange = candidate;
                quality = range.getQualityValue();
            }
        }
        if (quality == 0) {
            throw new HttpMediaTypeNotAcceptableException(List.of(MediaType.APPLICATION_JSON));
        }
    }
}
