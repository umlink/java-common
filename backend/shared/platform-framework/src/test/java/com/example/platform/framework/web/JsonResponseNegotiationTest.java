package com.example.platform.framework.web;

import com.example.platform.common.web.ApiResponse;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JsonResponseNegotiationTest {
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"*/*", "application/*", "text/plain, application/json;q=0.5",
            "application/*;q=0, application/json;q=0.5", "application/json;q=0, application/json;q=1",
            "application/json; charset=UTF-8", "application/json; charset=GBK, application/json;q=0.5",
            "application/json;charset=GBK;q=0, */*"})
    void acceptsJsonWhenTheMostSpecificMatchAllowsIt(String accept) throws HttpMediaTypeNotAcceptableException {
        JsonResponseNegotiation.requireAccepted(new ServletWebRequest(request(accept)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/plain", "*/*;q=0", "application/json;q=0, */*",
            "application/*, application/json;q=0", "*/*, application/*;q=0",
            "application/json;charset=GBK", "application/json;charset=ISO-8859-1", "application/json;charset=UTF-16",
            "application/json;charset=UTF-8;q=0, */*"})
    void rejectsMissingOrExcludedJsonMatches(String accept) {
        var error = assertThrows(HttpMediaTypeNotAcceptableException.class,
                () -> JsonResponseNegotiation.requireAccepted(new ServletWebRequest(request(accept))));
        assertThat(error.getSupportedMediaTypes()).containsExactly(MediaType.APPLICATION_JSON);
    }

    @ParameterizedTest
    @CsvSource({"POST,json", "PUT,wrapped", "DELETE,json", "PATCH,wrapped", "GET,json", "HEAD,wrapped"})
    void checksJsonBeforeInvocation(String verb, String method) throws Exception {
        var handler = new HandlerMethod(this, method);
        var request = request("application/json;q=0, */*");
        request.setMethod(verb);
        var interceptor = new JsonResponseNegotiation();
        assertThrows(HttpMediaTypeNotAcceptableException.class, () ->
                interceptor.preHandle(request, new MockHttpServletResponse(), handler));
    }

    @ParameterizedTest
    @CsvSource({"GET,download", "HEAD,download", "POST,download", "POST,events"})
    void leavesOtherResponseProtocolsToMvc(String verb, String method) throws Exception {
        var request = request("text/plain");
        request.setMethod(verb);
        assertThat(new JsonResponseNegotiation().preHandle(request, new MockHttpServletResponse(),
                new HandlerMethod(this, method))).isTrue();
    }

    public ApiResponse<String> json() { throw new AssertionError(); }
    public ResponseEntity<ApiResponse<Void>> wrapped() { throw new AssertionError(); }
    public ResponseEntity<byte[]> download() { throw new AssertionError(); }
    public SseEmitter events() { throw new AssertionError(); }

    private static MockHttpServletRequest request(String accept) {
        var request = new MockHttpServletRequest();
        if (accept != null) {
            request.addHeader(HttpHeaders.ACCEPT, accept);
        }
        return request;
    }
}
