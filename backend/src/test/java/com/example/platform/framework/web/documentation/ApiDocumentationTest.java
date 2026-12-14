package com.example.platform.framework.web.documentation;

import com.example.platform.common.web.ApiError;
import com.example.platform.common.web.ApiResponse;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.responses.ApiResponses;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.web.method.HandlerMethod;

import static org.assertj.core.api.Assertions.assertThat;

class ApiDocumentationTest {
    private final ApiDocumentation documentation = new ApiDocumentation();

    @Test
    void mergesMultipleErrorsWithoutAddingUnrelatedResponses() throws Exception {
        var operation = new Operation().responses(new ApiResponses());
        var handler = new HandlerMethod(this, "read");
        documentation.jsonResponses().customize(operation, handler);

        var responses = operation.getResponses();
        assertThat(responses).containsOnlyKeys("400", "406", "500");
        assertThat(responses.get("400").getDescription()).contains("VALIDATION_FAILED", "REQUEST_REJECTED");
        assertThat(responses.get("400").getContent().get("application/json").getSchema().get$ref())
                .isEqualTo("#/components/schemas/ApiFailureSchema");
        assertThat(responses.get("406").getContent()).isNull();
    }

    @Test
    void leavesNonJsonResponsesAlone() throws Exception {
        var operation = new Operation().responses(new ApiResponses());
        documentation.jsonResponses().customize(operation, new HandlerMethod(this, "download"));
        assertThat(operation.getResponses()).isEmpty();
    }

    @ApiErrors({ApiError.VALIDATION_FAILED, ApiError.REQUEST_REJECTED})
    public ResponseEntity<ApiResponse<String>> read() {
        throw new UnsupportedOperationException();
    }

    public ResponseEntity<byte[]> download() {
        throw new UnsupportedOperationException();
    }
}
