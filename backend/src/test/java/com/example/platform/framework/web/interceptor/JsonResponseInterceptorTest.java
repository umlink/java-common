package com.example.platform.framework.web.interceptor;

import com.example.platform.common.web.ApiResponse;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JsonResponseInterceptorTest {
    private final JsonResponseInterceptor interceptor = new JsonResponseInterceptor();

    @ParameterizedTest
    @CsvSource({"GET,json", "HEAD,wrapped", "POST,json", "POST,wrapped"})
    void selectsOnlyWritableJsonBeforeInvocation(String verb, String method) throws Exception {
        var handler = new HandlerMethod(this, method);
        var request = new MockHttpServletRequest(verb, "/test");
        var response = new MockHttpServletResponse();
        request.addHeader("Accept", "application/json;charset=GBK");
        assertThrows(HttpMediaTypeNotAcceptableException.class, () -> interceptor.preHandle(request, response, handler));
        assertThat(response.getContentType()).isNull();

        request.addHeader("Accept", "application/json;charset=UTF-8;q=0.5");
        assertThat(interceptor.preHandle(request, response, handler)).isTrue();
        assertThat(response.getContentType()).isEqualTo(MediaType.APPLICATION_JSON_VALUE);
    }

    @ParameterizedTest
    @CsvSource({"GET,download", "POST,events"})
    void leavesOtherProtocolsToMvc(String verb, String method) throws Exception {
        var request = new MockHttpServletRequest(verb, "/test");
        request.addHeader("Accept", "text/plain");
        var response = new MockHttpServletResponse();
        assertThat(interceptor.preHandle(request, response, new HandlerMethod(this, method))).isTrue();
        assertThat(response.getContentType()).isNull();
    }

    public ApiResponse<String> json() { throw new AssertionError(); }
    public ResponseEntity<ApiResponse<Void>> wrapped() { throw new AssertionError(); }
    public ResponseEntity<byte[]> download() { throw new AssertionError(); }
    public SseEmitter events() { throw new AssertionError(); }
}
