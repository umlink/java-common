package com.example.platform.framework.web;

import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.accept.HeaderContentNegotiationStrategy;
import org.springframework.web.context.request.NativeWebRequest;

/** Checks that a JSON response is acceptable before the use case performs a write. */
public final class JsonResponseNegotiation {
    private static final HeaderContentNegotiationStrategy ACCEPT_HEADER = new HeaderContentNegotiationStrategy();

    private JsonResponseNegotiation() {}

    public static void requireAccepted(NativeWebRequest request) throws HttpMediaTypeNotAcceptableException {
        // A specific exclusion such as application/json;q=0 takes precedence over a wildcard.
        MediaType bestRange = null;
        double quality = 0;
        for (MediaType range : ACCEPT_HEADER.resolveMediaTypes(request)) {
            if (!range.includes(MediaType.APPLICATION_JSON)) {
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
