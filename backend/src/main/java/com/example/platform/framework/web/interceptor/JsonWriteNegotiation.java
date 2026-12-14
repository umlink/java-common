package com.example.platform.framework.web.interceptor;

import com.example.platform.common.web.ApiPaths;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.accept.HeaderContentNegotiationStrategy;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Check the selected API representation after security and before the controller writes anything. */
@Component
public final class JsonWriteNegotiation implements WebMvcConfigurer, HandlerInterceptor {
    private static final HeaderContentNegotiationStrategy ACCEPT_HEADER = new HeaderContentNegotiationStrategy();
    private static final Set<MediaType> JSON_ONLY = Set.of(MediaType.APPLICATION_JSON);
    private final String prefix;

    JsonWriteNegotiation(@Value(ApiPaths.ROOT) String prefix) {
        this.prefix = prefix;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns(prefix + "/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws HttpMediaTypeNotAcceptableException {
        if (("POST".equals(request.getMethod()) || "PUT".equals(request.getMethod()))
                && JSON_ONLY.equals(request.getAttribute(HandlerMapping.PRODUCIBLE_MEDIA_TYPES_ATTRIBUTE))
                && !acceptsJson(request)) {
            throw new HttpMediaTypeNotAcceptableException(List.of(MediaType.APPLICATION_JSON));
        }
        return true;
    }

    public static boolean acceptsJson(HttpServletRequest request) throws HttpMediaTypeNotAcceptableException {
        // MVC checks compatibility, but a more specific q=0 still excludes JSON.
        MediaType best = null;
        for (MediaType range : ACCEPT_HEADER.resolveMediaTypes(new ServletWebRequest(request))) {
            if (!range.includes(MediaType.APPLICATION_JSON)) continue;
            MediaType mediaRange = range.removeQualityValue();
            if (best == null || mediaRange.isMoreSpecific(best.removeQualityValue())
                    || (mediaRange.equals(best.removeQualityValue()) && range.getQualityValue() > best.getQualityValue())) {
                best = range;
            }
        }
        return best != null && best.getQualityValue() > 0.0;
    }
}
