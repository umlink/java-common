package com.example.platform.framework.web;

import com.example.platform.common.web.ApiResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpEntity;
import org.springframework.http.MediaType;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.accept.HeaderContentNegotiationStrategy;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.HandlerMethod;

/** The business envelope has one representation, JSON encoded as UTF-8. */
public final class JsonResponseNegotiation {
    private static final HeaderContentNegotiationStrategy ACCEPT = new HeaderContentNegotiationStrategy();

    private JsonResponseNegotiation() {}

    public static boolean hasJsonEnvelope(HandlerMethod handler) {
        var type = ResolvableType.forMethodReturnType(handler.getMethod(), handler.getBeanType());
        if (HttpEntity.class.isAssignableFrom(type.toClass())) {
            type = type.as(HttpEntity.class).getGeneric(0);
        }
        return type.resolve() == ApiResponse.class;
    }

    public static void requireAccepted(NativeWebRequest request) throws HttpMediaTypeNotAcceptableException {
        // A specific application/json;q=0 overrides a positive wildcard even when MVC matched the route.
        MediaType best = null;
        double quality = 0;
        for (MediaType accepted : ACCEPT.resolveMediaTypes(request)) {
            MediaType range = normalizeQuality(accepted);
            MediaType type = range.removeQualityValue();
            if (!matchesJson(type)) {
                continue;
            }
            if (best == null || type.isMoreSpecific(best)) {
                best = type;
                quality = range.getQualityValue();
            } else if (type.equals(best)) {
                quality = Math.max(quality, range.getQualityValue());
            }
        }
        if (quality == 0) {
            throw new HttpMediaTypeNotAcceptableException(List.of(MediaType.APPLICATION_JSON));
        }
    }

    private static MediaType normalizeQuality(MediaType range) throws HttpMediaTypeNotAcceptableException {
        // Spring reads Q case-insensitively, but only validates and removes lowercase q.
        if (range.getParameters().keySet().stream().noneMatch("Q"::equals)) {
            return range;
        }
        var parameters = new LinkedHashMap<>(range.getParameters());
        parameters.put("q", parameters.remove("Q"));
        try {
            return new MediaType(range, parameters);
        } catch (IllegalArgumentException invalidQuality) {
            throw new HttpMediaTypeNotAcceptableException(List.of(MediaType.APPLICATION_JSON));
        }
    }

    private static boolean matchesJson(MediaType type) {
        // A range with an unsupported parameter (e.g. profile) cannot allow or exclude plain JSON.
        return type.includes(MediaType.APPLICATION_JSON)
                && type.getParameters().keySet().stream().allMatch("charset"::equalsIgnoreCase)
                && (type.getCharset() == null || StandardCharsets.UTF_8.equals(type.getCharset()));
    }
}
