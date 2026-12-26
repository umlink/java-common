package com.example.platform.framework.web;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.context.request.ServletWebRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JsonResponseNegotiationTest {
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"*/*", "application/*", "text/plain, application/json;q=0.5",
            "application/*;q=0, application/json;q=0.5", "application/json;q=0, application/json;q=1",
            "application/json;Q=0.5", "application/json;CHARSET=GBK;Q=1, application/json;Q=0.5",
            "application/json;charset=UTF-8", "application/json;charset=GBK, application/json;charset=UTF-8;q=0.5",
            "application/json;charset=GBK;q=0, */*", "application/json;profile=alpha;q=0, application/json"})
    void acceptsJsonWhenTheMostSpecificMatchAllowsIt(String accept) throws HttpMediaTypeNotAcceptableException {
        JsonResponseNegotiation.requireAccepted(request(accept));
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/plain", "*/*;q=0", "application/json;q=0, */*",
            "application/*, application/json;q=0", "*/*, application/*;q=0", "application/json;Q=0, */*",
            "application/json;Q=2", "application/json;Q=-0.5", "application/json;Q=invalid",
            "application/json;charset=GBK", "application/json;charset=ISO-8859-1", "application/json;charset=UTF-16",
            "application/json;charset=UTF-8;q=0, */*", "application/json;profile=alpha",
            "application/json;profile=alpha, application/json;q=0"})
    void rejectsMissingOrExcludedJsonMatches(String accept) {
        var error = assertThrows(HttpMediaTypeNotAcceptableException.class,
                () -> JsonResponseNegotiation.requireAccepted(request(accept)));
        assertThat(error.getSupportedMediaTypes()).containsExactly(MediaType.APPLICATION_JSON);
    }

    private static ServletWebRequest request(String accept) {
        var request = new MockHttpServletRequest();
        if (accept != null) {
            request.addHeader(HttpHeaders.ACCEPT, accept);
        }
        return new ServletWebRequest(request);
    }
}
