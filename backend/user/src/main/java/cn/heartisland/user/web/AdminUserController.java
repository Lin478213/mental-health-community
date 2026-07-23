package cn.heartisland.user.web;

import cn.heartisland.common.core.response.ApiResponse;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.user.UserException;
import cn.heartisland.user.service.TemporaryPasswordResult;
import cn.heartisland.user.service.UserAccountService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Account recovery endpoint. The generated password appears only in this response body. */
@RestController
@RequestMapping("/admin/users")
public class AdminUserController {
    private final UserAccountService accounts;
    private final TraceContextView traceContext;

    public AdminUserController(UserAccountService accounts, TraceContextView traceContext) {
        this.accounts = accounts;
        this.traceContext = traceContext;
    }

    @PostMapping("/{userId}/temporary-password")
    @PreAuthorize("hasAnyAuthority('ADMIN', 'SUPER_ADMIN')")
    public ApiResponse<TemporaryPasswordResponse> resetTemporaryPassword(@PathVariable long userId,
                                                                            @RequestBody TemporaryPasswordRequest request,
                                                                            Authentication authentication) {
        AuthenticatedUser actor = actor(authentication);
        TemporaryPasswordResult result = accounts.resetToTemporaryPassword(userId, actor.userId(), actor.roles(), request.reason());
        return ApiResponse.success(new TemporaryPasswordResponse(result.temporaryPassword(), result.expiresAt()),
                traceContext.currentTraceId().orElseGet(TraceId::generate));
    }

    private static AuthenticatedUser actor(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new UserException(AuthErrorCode.UNAUTHENTICATED, "admin endpoint without principal");
        }
        return user;
    }

    public record TemporaryPasswordRequest(@NotBlank @Size(max = 500) String reason) { }
    public record TemporaryPasswordResponse(String temporaryPassword, java.time.Instant expiresAt) { }
}
