package com.example.platform.framework.web.documentation;

import com.example.platform.common.web.ApiError;
import com.example.platform.framework.security.ApiSecurityConfig;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import java.util.Collections;
import java.util.EnumSet;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.web.method.HandlerMethod;

import static com.example.platform.common.web.ApiResponse.TRACE_HEADER;
import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

@Configuration(proxyBeanMethods = false)
@Profile("docs")
class ApiDocumentation {
    @Bean
    OpenApiCustomizer failureSchema() {
        return spec -> ModelConverters.getInstance(true).read(ApiFailureSchema.class)
                .forEach(spec.getComponents()::addSchemas);
    }

    @Bean
    OperationCustomizer jsonResponses() {
        return (operation, handler) -> {
            if (!hasJsonEnvelope(handler) && !handler.hasMethodAnnotation(ApiErrors.class)) {
                return operation;
            }

            var responses = operation.getResponses();
            boolean bearer = operation.getSecurity() != null && operation.getSecurity().stream()
                    .anyMatch(requirement -> requirement.containsKey(ApiSecurityConfig.BEARER_AUTH));
            var errors = jsonErrors(operation, handler, bearer);
            responses.putIfAbsent("406", new ApiResponse().description("Accept 不允许该接口的响应类型，正文为空"));
            errors.forEach(error -> addFailure(operation, error));
            if (bearer) {
                responses.get("401").addHeaderObject(HttpHeaders.WWW_AUTHENTICATE, requiredHeader());
            }
            responses.values().forEach(response -> response.addHeaderObject(TRACE_HEADER, requiredHeader()));
            return operation;
        };
    }

    private static EnumSet<ApiError> jsonErrors(Operation operation, HandlerMethod handler, boolean bearer) {
        var errors = EnumSet.of(ApiError.INTERNAL_ERROR);
        if (bearer) {
            errors.add(ApiError.UNAUTHENTICATED);
            errors.add(ApiError.SERVICE_UNAVAILABLE);
        }
        if (operation.getRequestBody() != null) {
            errors.add(ApiError.UNSUPPORTED_MEDIA_TYPE);
        }
        boolean hasParameters = operation.getParameters() != null && !operation.getParameters().isEmpty();
        if (operation.getRequestBody() != null || hasParameters) {
            errors.add(ApiError.VALIDATION_FAILED);
        }
        var declared = handler.getMethodAnnotation(ApiErrors.class);
        if (declared != null) {
            Collections.addAll(errors, declared.value());
        }
        return errors;
    }

    private static boolean hasJsonEnvelope(HandlerMethod handler) {
        var type = ResolvableType.forMethodReturnType(handler.getMethod(), handler.getBeanType());
        if (HttpEntity.class.isAssignableFrom(type.toClass())) {
            type = type.as(HttpEntity.class).getGeneric(0);
        }
        return type.resolve() == com.example.platform.common.web.ApiResponse.class;
    }

    private static Header requiredHeader() {
        return new Header().required(true).schema(new StringSchema());
    }

    private static void addFailure(Operation operation, ApiError error) {
        String status = Integer.toString(error.status());
        String reason = error.code() + "，" + error.message();
        var responses = operation.getResponses();
        var response = responses.computeIfAbsent(status, ignored -> new ApiResponse());
        String description = response.getDescription();
        response.setDescription(description == null ? reason : description + "。" + reason);
        if (response.getContent() == null && error != ApiError.NOT_ACCEPTABLE) {
            var schema = new Schema<>().$ref("#/components/schemas/ApiFailureSchema");
            response.setContent(new Content().addMediaType(APPLICATION_JSON_VALUE, new MediaType().schema(schema)));
        }
    }
}
