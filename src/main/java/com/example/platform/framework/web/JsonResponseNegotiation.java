package com.example.platform.framework.web;

import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.accept.HeaderContentNegotiationStrategy;
import org.springframework.web.context.request.NativeWebRequest;

/** Check the response format before a JSON write commits any business changes. */
public final class JsonResponseNegotiation {
    private static final HeaderContentNegotiationStrategy ACCEPT = new HeaderContentNegotiationStrategy();

    private JsonResponseNegotiation() {}

    public static void requireAccepted(NativeWebRequest request) throws HttpMediaTypeNotAcceptableException {
        // A specific application/json;q=0 overrides a positive wildcard even when MVC matched the route.
        MediaType best = null;
        double quality = 0;
        for (MediaType range : ACCEPT.resolveMediaTypes(request)) {
            if (!range.includes(MediaType.APPLICATION_JSON)) {
                continue;
            }
            MediaType type = range.removeQualityValue();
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
}
