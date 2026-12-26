package com.example.platform.admin;

import com.example.platform.architecture.ApplicationBoundaries;
import com.example.platform.common.web.ApiResponse;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.ResolvableType;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static org.junit.jupiter.api.Assertions.assertThrows;

class ModuleBoundariesTest extends ApplicationBoundaries {
    ModuleBoundariesTest() {
        super(AdminApplication.class, "h5");
    }

    record SampleResponse(String id) {}

    @Test
    void collectionPayloadsCheckTheElementOwner() {
        var responses = ResolvableType.forClassWithGenerics(List.class, SampleResponse.class);
        checkDto(responses, "com.example.platform.admin");
        assertThrows(AssertionError.class, () -> checkDto(responses, "com.example.platform.admin.other.dto.response"));
    }

    @ResponseBody
    @RequestMapping(produces = "application/json")
    interface SupportedResponses {
        @GetMapping ResponseEntity<ApiResponse<Void>> result();
        @GetMapping ResponseEntity<Void> noContent();
        @GetMapping(produces = "application/octet-stream") ResponseEntity<Resource> file();
        @GetMapping(produces = "text/event-stream") SseEmitter events();
    }

    @ResponseBody
    interface DirectResponse {
        @GetMapping SampleResponse get();
    }

    interface DirectEntity {
        @GetMapping(produces = "application/json") ResponseEntity<List<SampleResponse>> list();
    }

    @ResponseBody
    interface InvalidRequest {
        @PostMapping ResponseEntity<Void> save(@RequestBody SampleResponse input);
    }

    @Test
    void jsonRequiresAnEnvelopeAndValidatesInputEvenWithNoResponseBody() {
        checkEndpoints(SupportedResponses.class);
        assertThrows(AssertionError.class, () -> checkEndpoints(DirectResponse.class));
        assertThrows(AssertionError.class, () -> checkEndpoints(DirectEntity.class));
        assertThrows(AssertionError.class, () -> checkEndpoints(InvalidRequest.class));
    }
}
