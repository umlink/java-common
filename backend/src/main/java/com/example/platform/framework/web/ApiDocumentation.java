package com.example.platform.framework.web;

import com.example.platform.common.web.ApiError;
import com.example.platform.common.web.ApiFailureSchema;
import com.example.platform.common.web.ErrorCode;
import com.example.platform.framework.security.ApiSecurityConfig;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.AnnotatedElementUtils;

@Configuration(proxyBeanMethods = false)
@Profile("docs")
public class ApiDocumentation {
    @Bean
    OpenApiCustomizer failureSchema() {
        return spec -> ModelConverters.getInstance(true).read(ApiFailureSchema.class)
                .forEach(spec.getComponents()::addSchemas);
    }

    @Bean
    OperationCustomizer commonErrors() {
        return (operation, handler) -> {
            if (operation.getSecurity() != null && operation.getSecurity().stream()
                    .anyMatch(requirement -> requirement.containsKey(ApiSecurityConfig.BEARER_AUTH))) {
                addError(operation, ApiError.UNAUTHENTICATED);
            }
            if (operation.getRequestBody() != null) {
                addError(operation, ApiError.UNSUPPORTED_MEDIA_TYPE);
            }
            if (operation.getRequestBody() != null || operation.getParameters() != null) {
                addError(operation, ApiError.VALIDATION_FAILED);
            }
            operation.getResponses().putIfAbsent("406", new ApiResponse().description("不接受响应格式，正文为空"));
            addDeclared(operation, AnnotatedElementUtils.findMergedAnnotation(handler.getBeanType(), ApiErrors.class));
            addDeclared(operation, handler.getMethodAnnotation(ApiErrors.class));
            return operation;
        };
    }

    private static void addDeclared(Operation operation, ApiErrors declared) {
        if (declared != null) {
            for (ApiError error : declared.value()) addError(operation, error);
        }
    }

    /** Share the HTTP mapping of each module, preserving multiple reasons for the same status. */
    public static void addError(Operation operation, ErrorCode error) {
        String status = Integer.toString(error.status());
        String reason = error.code() + "，" + error.message();
        var responses = operation.getResponses();
        var response = responses.get(status);
        if (response != null) {
            if (!response.getDescription().contains(reason)) {
                response.setDescription(response.getDescription() + "。" + reason);
            }
            return;
        }
        var schema = new Schema<>().$ref("#/components/schemas/ApiFailureSchema");
        var content = new Content().addMediaType("application/json", new MediaType().schema(schema));
        response = new ApiResponse().description(reason).content(content);
        if (error.status() == 429) {
            response.addHeaderObject("Retry-After", new Header().description("等待秒数").schema(new IntegerSchema()));
        }
        responses.addApiResponse(status, response);
    }
}
