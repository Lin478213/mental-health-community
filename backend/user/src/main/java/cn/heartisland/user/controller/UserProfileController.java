package cn.heartisland.user.controller;

import cn.heartisland.common.core.response.ApiResponse;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.user.UserException;
import cn.heartisland.user.entity.UserAccount;
import cn.heartisland.user.service.UserAccountService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

@RestController
@RequestMapping("/users")
public class UserProfileController {
    private static final String REFRESH_COOKIE = "heart_island_refresh";
    private final UserAccountService accounts;
    private final TraceContextView traceContext;

    public UserProfileController(UserAccountService accounts, TraceContextView traceContext) {
        this.accounts = accounts;
        this.traceContext = traceContext;
    }

    @GetMapping("/me")
    public ApiResponse<UserProfile> me(Authentication authentication) {
        return success(UserProfile.from(accounts.get(user(authentication))));
    }

    @PatchMapping("/me")
    public ApiResponse<UserProfile> update(@RequestBody UpdateProfileRequest request, Authentication authentication) {
        return success(UserProfile.from(accounts.updateProfile(user(authentication), request.nickname(),
                request.avatarFileId(), request.bio())));
    }

    @PostMapping("/me/password")
    public ResponseEntity<Void> changePassword(@RequestBody ChangePasswordRequest request, Authentication authentication,
                                                HttpServletRequest httpRequest) {
        accounts.changePassword(user(authentication), request.currentPassword(), request.newPassword());
        ResponseCookie clear = ResponseCookie.from(REFRESH_COOKIE, "").httpOnly(true).secure(httpRequest.isSecure())
                .sameSite("Lax").path("/api/auth").maxAge(Duration.ZERO).build();
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, clear.toString()).build();
    }

    private long user(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new UserException(AuthErrorCode.UNAUTHENTICATED, "user endpoint without principal");
        }
        return user.userId();
    }

    private ApiResponse<UserProfile> success(UserProfile data) {
        return ApiResponse.success(data, traceContext.currentTraceId().orElseGet(TraceId::generate));
    }

    public record UpdateProfileRequest(@NotBlank @Size(max = 50) String nickname, Long avatarFileId,
                                       @Size(max = 500) String bio) { }
    public record ChangePasswordRequest(@NotBlank String currentPassword,
                                        @NotBlank @Size(min = 8, max = 72) String newPassword) { }
    public record UserProfile(String id, String nickname, String avatarFileId, String bio, String status,
                              java.util.Set<String> roles, boolean mustChangePassword) {
        static UserProfile from(UserAccount user) {
            return new UserProfile(Long.toString(user.id()), user.nickname(),
                    user.avatarFileId() == null ? null : Long.toString(user.avatarFileId()), user.bio(),
                    user.status().name(), user.roles(), user.mustChangePassword());
        }
    }
}
