package cn.heartisland.user.controller;

import cn.heartisland.common.core.response.ApiResponse;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.user.UserException;
import cn.heartisland.user.entity.UserAccount;
import cn.heartisland.user.service.AuthenticationResult;
import cn.heartisland.user.service.UserAccountService;
import cn.heartisland.user.service.RefreshSessionService;
import cn.heartisland.user.entity.RotatedRefreshToken;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;

@RestController
@RequestMapping("/auth")
public class AuthController {
    private static final String REFRESH_COOKIE = "heart_island_refresh";
    private final UserAccountService accounts;
    private final RefreshSessionService sessions;
    private final TraceContextView traceContext;
    private final List<String> allowedOrigins;

    public AuthController(UserAccountService accounts, RefreshSessionService sessions,
                          TraceContextView traceContext,
                          cn.heartisland.common.web.config.CommonWebProperties webProperties) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.traceContext = traceContext;
        this.allowedOrigins = webProperties.getAllowedOrigins();
    }

    @PostMapping("/register")
    public ApiResponse<UserView> register(@RequestBody RegisterRequest request) {
        return success(UserView.from(accounts.register(request.email(), request.password(), request.nickname())));
    }

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<LoginResponse>> login(@RequestBody LoginRequest request,
                                                              HttpServletRequest httpRequest) {
        AuthenticationResult result = accounts.authenticate(request.email(), request.password());
        var refresh = sessions.create(result.user());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookie(refresh.token(), refresh.expiresAt(), httpRequest.isSecure()).toString())
                .body(success(LoginResponse.from(result)));
    }

    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<LoginResponse>> refresh(HttpServletRequest request) {
        requireAllowedOrigin(request);
        String rawToken = cookieValue(request).orElseThrow(() ->
                new UserException(AuthErrorCode.TOKEN_INVALID, "refresh cookie missing"));
        RotatedRefreshToken rotated = sessions.rotate(rawToken);
        AuthenticationResult result = accounts.issueAccess(rotated.user());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookie(rotated.token().token(), rotated.token().expiresAt(), request.isSecure()).toString())
                .body(success(LoginResponse.from(result)));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(Authentication authentication, HttpServletRequest request) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new UserException(AuthErrorCode.UNAUTHENTICATED, "logout without user");
        }
        sessions.revokeAll(user.userId());
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, clearRefreshCookie(request.isSecure()).toString())
                .build();
    }

    private ApiResponse<UserView> success(UserView data) {
        return ApiResponse.success(data, traceContext.currentTraceId().orElseGet(TraceId::generate));
    }

    private ApiResponse<LoginResponse> success(LoginResponse data) {
        return ApiResponse.success(data, traceContext.currentTraceId().orElseGet(TraceId::generate));
    }

    private void requireAllowedOrigin(HttpServletRequest request) {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin == null || !allowedOrigins.contains(origin)) {
            throw new UserException(AuthErrorCode.ACCESS_DENIED, "refresh origin is not allowed");
        }
    }

    private static java.util.Optional<String> cookieValue(HttpServletRequest request) {
        if (request.getCookies() == null) return java.util.Optional.empty();
        return Arrays.stream(request.getCookies())
                .filter(cookie -> REFRESH_COOKIE.equals(cookie.getName()))
                .map(Cookie::getValue)
                .findFirst();
    }

    private static ResponseCookie refreshCookie(String value, java.time.Instant expiresAt, boolean secure) {
        return ResponseCookie.from(REFRESH_COOKIE, value)
                .httpOnly(true).secure(secure).sameSite("Lax")
                .path("/api/auth").maxAge(Duration.between(java.time.Instant.now(), expiresAt)).build();
    }

    private static ResponseCookie clearRefreshCookie(boolean secure) {
        return ResponseCookie.from(REFRESH_COOKIE, "").httpOnly(true).secure(secure).sameSite("Lax")
                .path("/api/auth").maxAge(Duration.ZERO).build();
    }

    public record RegisterRequest(@Email @NotBlank String email, @NotBlank @Size(min = 8, max = 72) String password,
                                  @Size(max = 50) String nickname) { }
    public record LoginRequest(@Email @NotBlank String email, @NotBlank String password) { }
    public record UserView(String id, String nickname, String status, java.util.Set<String> roles,
                           boolean mustChangePassword) {
        static UserView from(UserAccount account) {
            return new UserView(Long.toString(account.id()), account.nickname(), account.status().name(),
                    account.roles(), account.mustChangePassword());
        }
    }
    public record LoginResponse(String accessToken, long expiresIn, UserView user, boolean mustChangePassword) {
        static LoginResponse from(AuthenticationResult result) {
            return new LoginResponse(result.accessToken(), result.expiresIn().toSeconds(), UserView.from(result.user()),
                    result.user().mustChangePassword());
        }
    }
}
