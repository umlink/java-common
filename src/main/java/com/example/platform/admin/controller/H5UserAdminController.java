package com.example.platform.admin.controller;

import com.example.platform.common.web.ApiResponse;
import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.user.config.H5AuthSettings;
import com.example.platform.user.config.UserRoutes;
import com.example.platform.user.domain.UserAuthError;
import com.example.platform.user.domain.UserAuthFailure;
import com.example.platform.user.service.H5UserService;
import com.example.platform.user.service.H5UserService.UserSummary;
import com.example.platform.user.web.UserAuthErrors;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile(H5AuthSettings.PROFILE)
@SecurityRequirement(name = ApiSecurityConfig.BEARER_AUTH)
public class H5UserAdminController {
    private final H5UserService users;

    public H5UserAdminController(H5UserService users) {
        this.users = users;
    }

    @PostMapping(path = UserRoutes.ADMIN, consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiResponse<UserSummary>> create(@RequestBody CreateUser input, HttpServletResponse response) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(users.create(input.username(), input.password()),
                        response.getHeader(ApiResponse.TRACE_HEADER)));
    }

    @ExceptionHandler(UserAuthFailure.class)
    ResponseEntity<ApiResponse<Void>> error(UserAuthFailure failure, HttpServletResponse response) {
        return ResponseEntity.status(UserAuthErrors.http(failure.error()).status()).cacheControl(CacheControl.noStore())
                .body(ApiResponse.error(UserAuthErrors.http(failure.error()), response.getHeader(ApiResponse.TRACE_HEADER)));
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<ApiResponse<Void>> unavailable(HttpServletResponse response) {
        return error(new UserAuthFailure(UserAuthError.UNAVAILABLE), response);
    }

    @Schema(requiredProperties = {"username", "password"})
    public record CreateUser(String username, String password) {}
}
