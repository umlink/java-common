package com.example.platform.h5.controller.chat;

import com.example.platform.chat.domain.ChatIdentity;
import com.example.platform.common.web.ApiResponse;
import com.example.platform.framework.web.HttpReplies;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

final class ChatHttp {
    private ChatHttp() {}

    static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    static String owner(Jwt actor) {
        return ChatIdentity.owner(actor.getClaimAsString("iss"), actor.getSubject());
    }

    static <T> ResponseEntity<ApiResponse<T>> result(HttpStatus status, T data, HttpServletResponse response) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .body(HttpReplies.success(data, response));
    }
}
