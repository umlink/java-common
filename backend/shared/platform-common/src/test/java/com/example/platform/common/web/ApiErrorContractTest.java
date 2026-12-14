package com.example.platform.common.web;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApiErrorContractTest {
    @Test
    void publishedCodesRemainUniqueAndKeepTheirDefaultHttpStatus() {
        Map<String, Integer> statuses = new HashMap<>();
        for (ApiError error : ApiError.values()) {
            assertNull(statuses.put(error.code(), error.status()), error.code());
            assertTrue(error.code().matches("[A-Z][A-Z0-9_]*"), error.code());
            assertEquals(error.code(), ApiResponse.error(error, "trace").getCode());
        }
        Map<String, Integer> published = Map.ofEntries(
                Map.entry("REQUEST_REJECTED", 400), Map.entry("VALIDATION_FAILED", 400),
                Map.entry("UNAUTHENTICATED", 401), Map.entry("FORBIDDEN", 403),
                Map.entry("NOT_FOUND", 404), Map.entry("METHOD_NOT_ALLOWED", 405),
                Map.entry("ALREADY_EXISTS", 409), Map.entry("STATE_CONFLICT", 409),
                Map.entry("NOT_ACCEPTABLE", 406), Map.entry("IDEMPOTENCY_KEY_REUSED", 409),
                Map.entry("PAYLOAD_TOO_LARGE", 413), Map.entry("UNSUPPORTED_MEDIA_TYPE", 415),
                Map.entry("SERVICE_UNAVAILABLE", 503), Map.entry("INTERNAL_ERROR", 500));
        published.forEach((code, status) -> assertEquals(status, statuses.get(code), code));
        assertEquals("OK", ApiResponse.success(null, "trace").getCode());
    }
}
