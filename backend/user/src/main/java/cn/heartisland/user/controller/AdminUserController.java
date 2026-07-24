package cn.heartisland.user.controller;

import cn.heartisland.common.core.response.ApiResponse;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.user.UserException;
import cn.heartisland.user.service.TemporaryPasswordResult;
import cn.heartisland.user.service.UserAccountService;
import cn.heartisland.user.service.VolunteerApplicationService;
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
@RequestMapping("/admin")
public class AdminUserController {
    private final UserAccountService accounts;
    private final VolunteerApplicationService volunteerApplications;
    private final TraceContextView traceContext;

    public AdminUserController(UserAccountService accounts, VolunteerApplicationService volunteerApplications,
                               TraceContextView traceContext) {
        this.accounts = accounts;
        this.volunteerApplications = volunteerApplications;
        this.traceContext = traceContext;
    }

    @PostMapping("/users/{userId}/temporary-password")
    @PreAuthorize("hasAnyAuthority('ADMIN', 'SUPER_ADMIN')")
    public ApiResponse<TemporaryPasswordResponse> resetTemporaryPassword(@PathVariable long userId,
                                                                            @RequestBody TemporaryPasswordRequest request,
                                                                            Authentication authentication) {
        AuthenticatedUser actor = actor(authentication);
        TemporaryPasswordResult result = accounts.resetToTemporaryPassword(userId, actor.userId(), actor.roles(), request.reason());
        return ApiResponse.success(new TemporaryPasswordResponse(result.temporaryPassword(), result.expiresAt()),
                traceContext.currentTraceId().orElseGet(TraceId::generate));
    }

    @PostMapping("/volunteer-applications/{applicationId}/actions")
    @PreAuthorize("hasAnyAuthority('ADMIN', 'SUPER_ADMIN')")
    public ApiResponse<VolunteerApplicationController.VolunteerApplicationView> reviewVolunteerApplication(
            @PathVariable long applicationId, @RequestBody VolunteerReviewRequest request,
            Authentication authentication) {
        AuthenticatedUser actor = actor(authentication);
        VolunteerApplicationService.ReviewAction action;
        try {
            action = VolunteerApplicationService.ReviewAction.valueOf(request.action().trim().toUpperCase(java.util.Locale.ROOT));
        } catch (RuntimeException ex) {
            throw new UserException(cn.heartisland.user.UserErrorCode.VOLUNTEER_APPLICATION_INVALID, "review action");
        }
        var result = volunteerApplications.review(applicationId, actor.userId(), actor.roles(), action, request.reviewNote());
        return ApiResponse.success(VolunteerApplicationController.VolunteerApplicationView.from(result),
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
    public record VolunteerReviewRequest(@NotBlank @Size(max = 30) String action,
                                         @NotBlank @Size(max = 1000) String reviewNote) { }
}
