package com.example.platform.h5.auth;

import com.example.platform.common.web.ApiResponse;
import com.example.platform.user.config.H5AuthSettings;
import com.example.platform.user.config.UserRoutes;
import com.example.platform.user.domain.UserAuthError;
import com.example.platform.user.domain.UserAuthFailure;
import com.example.platform.user.service.H5SessionService;
import com.example.platform.user.service.H5SessionService.Access;
import com.example.platform.user.web.UserAuthErrors;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile(H5AuthSettings.PROFILE)
@RequestMapping(path = UserRoutes.H5, produces = MediaType.APPLICATION_JSON_VALUE)
public class H5AuthController {
    private static final String WEB_CLIENT = "web";
    private static final String SESSION_COOKIE = "__Secure-h5_session";
    private static final String LOOPBACK_COOKIE = "h5_session_dev";
    private final H5SessionService service;
    private final H5AuthSettings settings;
    private final String cookiePath;

    public H5AuthController(H5SessionService service, H5AuthSettings settings,
                            @Value(UserRoutes.H5) String cookiePath) {
        this.service = service;
        this.settings = settings;
        this.cookiePath = cookiePath;
    }

    @PostMapping(path = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Parameter(name = UserRoutes.AUTH_HEADER, in = ParameterIn.HEADER, required = true,
            schema = @Schema(allowableValues = WEB_CLIENT))
    public ResponseEntity<ApiResponse<Access>> login(@RequestBody Credentials input, HttpServletRequest request,
                                                     HttpServletResponse response) {
        authorizeClient(request);
        var login = service.start(input.username(), input.password(), request.getRemoteAddr(), cookie(request));
        return reply(login.access(), cookieHeader(request, login.session(), H5AuthSettings.SESSION_TTL), response);
    }

    @PostMapping(path = "/session", consumes = MediaType.APPLICATION_JSON_VALUE)
    @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(type = "object", example = "{}")))
    @Parameter(name = UserRoutes.AUTH_HEADER, in = ParameterIn.HEADER, required = true,
            schema = @Schema(allowableValues = WEB_CLIENT))
    public ResponseEntity<ApiResponse<Access>> session(HttpServletRequest request, HttpServletResponse response) {
        authorizeClient(request);
        return reply(service.restore(cookie(request)), null, response);
    }

    @PostMapping(path = "/logout", consumes = MediaType.APPLICATION_JSON_VALUE)
    @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(type = "object", example = "{}")))
    @Parameter(name = UserRoutes.AUTH_HEADER, in = ParameterIn.HEADER, required = true,
            schema = @Schema(allowableValues = WEB_CLIENT))
    public ResponseEntity<ApiResponse<Void>> logout(HttpServletRequest request, HttpServletResponse response) {
        authorizeClient(request);
        service.end(cookie(request));
        return reply(null, cookieHeader(request, "", Duration.ZERO), response);
    }

    @ExceptionHandler(UserAuthFailure.class)
    ResponseEntity<ApiResponse<Void>> error(UserAuthFailure failure, HttpServletResponse response) {
        var result = ResponseEntity.status(UserAuthErrors.http(failure.error()).status()).cacheControl(CacheControl.noStore());
        if (failure.error() == UserAuthError.TOO_MANY_ATTEMPTS) result.header(HttpHeaders.RETRY_AFTER, "60");
        return result.body(ApiResponse.error(UserAuthErrors.http(failure.error()), response.getHeader(ApiResponse.TRACE_HEADER)));
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<ApiResponse<Void>> unavailable(HttpServletResponse response) {
        return error(new UserAuthFailure(UserAuthError.UNAVAILABLE), response);
    }

    private static void authorizeClient(HttpServletRequest request) {
        // Non-simple POSTs plus the application's no-CORS policy block cross-site forms.
        String site = request.getHeader("Sec-Fetch-Site");
        if (!WEB_CLIENT.equals(request.getHeader(UserRoutes.AUTH_HEADER)) || (site != null && !"same-origin".equals(site))) {
            throw new UserAuthFailure(UserAuthError.FORBIDDEN);
        }
    }

    private String cookie(HttpServletRequest request) {
        var values = request.getCookies();
        if (values != null) {
            for (var item : values) {
                if (name(request).equals(item.getName())) return item.getValue();
            }
        }
        return null;
    }

    private String cookieHeader(HttpServletRequest request, String value, Duration ttl) {
        String name = name(request);
        return ResponseCookie.from(name, value).httpOnly(true).secure(SESSION_COOKIE.equals(name))
                .sameSite("Strict").path(cookiePath).maxAge(ttl).build().toString();
    }

    private String name(HttpServletRequest request) {
        String host = request.getServerName();
        return settings.allowInsecureLoopbackCookie() && ("127.0.0.1".equals(host) || "localhost".equals(host))
                && "127.0.0.1".equals(request.getRemoteAddr()) ? LOOPBACK_COOKIE : SESSION_COOKIE;
    }

    private static <T> ResponseEntity<ApiResponse<T>> reply(T data, String cookie, HttpServletResponse response) {
        var builder = ResponseEntity.ok().cacheControl(CacheControl.noStore());
        if (cookie != null) builder.header(HttpHeaders.SET_COOKIE, cookie);
        return builder.body(ApiResponse.success(data, response.getHeader(ApiResponse.TRACE_HEADER)));
    }

    @Schema(requiredProperties = {"username", "password"})
    public record Credentials(String username, String password) {}
}
