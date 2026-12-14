package com.example.platform.user.web;

import com.example.platform.framework.web.ApiDocumentation;
import com.example.platform.user.config.UserRoutes;
import com.example.platform.user.domain.UserAuthError;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.HeaderParameter;
import io.swagger.v3.oas.models.parameters.RequestBody;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;

@Component
@Order(0)
@Profile("docs & h5-auth")
public class UserApiDocs implements OperationCustomizer {
    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface H5Request {
        boolean emptyBody() default false;
    }

    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface UserErrors {
        UserAuthError[] value();
    }

    @Override
    public Operation customize(Operation operation, HandlerMethod handler) {
        var request = handler.getMethodAnnotation(H5Request.class);
        if (request != null) {
            operation.addParametersItem(new HeaderParameter().name(UserRoutes.AUTH_HEADER).required(true)
                    .schema(new StringSchema()._enum(List.of(UserRoutes.WEB_CLIENT))));
            if (request.emptyBody()) {
                var schema = new Schema<>();
                schema.setExample(Map.of());
                schema.setTypes(Set.of("object"));
                var empty = new MediaType().schema(schema);
                operation.requestBody(new RequestBody().content(new Content().addMediaType("application/json", empty)));
            }
            ApiDocumentation.addError(operation, UserAuthErrors.http(UserAuthError.FORBIDDEN));
            ApiDocumentation.addError(operation, UserAuthErrors.http(UserAuthError.UNAVAILABLE));
        }
        var errors = handler.getMethodAnnotation(UserErrors.class);
        if (errors != null) {
            for (var error : errors.value()) ApiDocumentation.addError(operation, UserAuthErrors.http(error));
        }
        return operation;
    }
}
