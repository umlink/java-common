package com.example.platform.h5.controller.chat;

import com.example.platform.chat.domain.ChatError;
import com.example.platform.framework.web.ApiDocumentation;
import com.example.platform.h5.advice.H5ChatExceptionHandler;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.models.Operation;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;

@Component
@Profile("docs & chat")
class ChatApiDocs implements OperationCustomizer {
    @Target({ElementType.METHOD, ElementType.ANNOTATION_TYPE})
    @Retention(RetentionPolicy.RUNTIME)
    @interface ChatErrors {
        ChatError[] value();
    }

    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    @ApiResponses({
            @ApiResponse(responseCode = "202", description = "首次受理", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "200", description = "同键同参重放", useReturnTypeSchema = true)
    })
    @ChatErrors({ChatError.NOT_FOUND, ChatError.MODEL_CHANGED, ChatError.CONFIRM_PROVIDER, ChatError.PROVIDER_BLOCKED,
            ChatError.ATTACHMENT_UNAVAILABLE, ChatError.UNSUPPORTED_FILE, ChatError.CONTEXT_LIMIT, ChatError.KEY_CONFLICT,
            ChatError.SESSION_BUSY, ChatError.TOO_MANY_REQUESTS, ChatError.SYSTEM_BUSY})
    @interface RunResponses {
        boolean retry() default false;
    }

    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "对话事件流",
                    content = @Content(mediaType = MediaType.TEXT_EVENT_STREAM_VALUE, schema = @Schema(type = "string"))),
            @ApiResponse(responseCode = "204", description = "已降级为快照，改查任务状态", content = @Content)
    })
    @ChatErrors({ChatError.NOT_FOUND, ChatError.SYSTEM_BUSY, ChatError.TOO_MANY_REQUESTS})
    @interface StreamResponses {}

    @Override
    public Operation customize(Operation operation, HandlerMethod handler) {
        if (!handler.getBeanType().getPackageName().equals(ChatApiDocs.class.getPackageName())) return operation;
        ApiDocumentation.addError(operation, H5ChatExceptionHandler.http(ChatError.DEPENDENCY_UNAVAILABLE));
        var errors = handler.getMethodAnnotation(ChatErrors.class);
        if (errors != null) {
            for (var error : errors.value()) ApiDocumentation.addError(operation, H5ChatExceptionHandler.http(error));
        }
        var run = handler.getMethodAnnotation(RunResponses.class);
        if (run != null) {
            if (run.retry()) ApiDocumentation.addError(operation, H5ChatExceptionHandler.http(ChatError.RETRY_NOT_ALLOWED));
            operation.description("MODEL_CHANGED 时刷新模型，CONFIRM_PROVIDER 时需用户确认。"
                    + "同键异参返回 KEY_CONFLICT。TOO_MANY_REQUESTS 表示账号限流，SYSTEM_BUSY 表示实例容量已满。"
                    + "结果未知时用原键和原参数核对。");
        }
        return operation;
    }
}
