package cn.heartisland.admin.controller;

import cn.heartisland.admin.AdminErrorCode;
import cn.heartisland.admin.service.AdminService;
import cn.heartisland.common.core.response.ApiResponse;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.common.web.error.BusinessException;
import cn.heartisland.user.service.TemporaryPasswordResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class AdminController {
    private final AdminService admin;
    private final TraceContextView traceContext;

    public AdminController(AdminService admin, TraceContextView traceContext) { this.admin = admin; this.traceContext = traceContext; }

    @PostMapping("/auth/reauthenticate")
    public ApiResponse<AdminService.ReauthView> reauthenticate(@Valid @RequestBody ReauthRequest request, Authentication authentication) {
        return success(admin.reauthenticate(actor(authentication), request.password(), request.operation()));
    }

    @GetMapping("/admin/dashboard")
    @PreAuthorize("hasAnyAuthority('ADMIN', 'SUPER_ADMIN')")
    public ApiResponse<AdminService.DashboardView> dashboard(Authentication authentication) { return success(admin.dashboard(actor(authentication))); }

    @GetMapping("/admin/users")
    @PreAuthorize("hasAnyAuthority('ADMIN', 'SUPER_ADMIN')")
    public ApiResponse<List<AdminService.UserView>> users(@RequestParam(required = false) String status, @RequestParam(required = false) String role,
                                                          @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size, Authentication authentication) {
        return success(admin.users(actor(authentication), status, role, page, size));
    }

    @PostMapping("/admin/users")
    @PreAuthorize("hasAuthority('SUPER_ADMIN')")
    public ApiResponse<TemporaryPasswordResult> createUser(@Valid @RequestBody CreateUserRequest request,
                                                           @RequestHeader("X-Reauth-Token") String reauthToken, Authentication authentication) {
        return success(admin.createAdmin(actor(authentication), reauthToken, request.email(), request.nickname(), request.reason()));
    }

    @PutMapping("/admin/users/{userId}/roles/{roleCode}")
    @PreAuthorize("hasAuthority('SUPER_ADMIN')")
    public ResponseEntity<Void> grantRole(@PathVariable long userId, @PathVariable String roleCode,
                                          @Valid @RequestBody ReasonRequest request, @RequestHeader("X-Reauth-Token") String token,
                                          Authentication authentication) {
        admin.grantRole(actor(authentication), token, userId, roleCode, request.reason()); return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/admin/users/{userId}/roles/{roleCode}")
    @PreAuthorize("hasAuthority('SUPER_ADMIN')")
    public ResponseEntity<Void> revokeRole(@PathVariable long userId, @PathVariable String roleCode,
                                           @Valid @RequestBody ReasonRequest request, @RequestHeader("X-Reauth-Token") String token,
                                           Authentication authentication) {
        admin.revokeRole(actor(authentication), token, userId, roleCode, request.reason()); return ResponseEntity.noContent().build();
    }

    @PostMapping("/admin/users/{userId}/disable")
    @PreAuthorize("hasAuthority('SUPER_ADMIN')")
    public ResponseEntity<Void> disable(@PathVariable long userId, @Valid @RequestBody ReasonRequest request,
                                        @RequestHeader("X-Reauth-Token") String token, Authentication authentication) {
        admin.disable(actor(authentication), token, userId, request.reason()); return ResponseEntity.noContent().build();
    }

    @PostMapping("/admin/users/{userId}/enable")
    @PreAuthorize("hasAuthority('SUPER_ADMIN')")
    public ResponseEntity<Void> enable(@PathVariable long userId, @Valid @RequestBody ReasonRequest request,
                                       @RequestHeader("X-Reauth-Token") String token, Authentication authentication) {
        admin.enable(actor(authentication), token, userId, request.reason()); return ResponseEntity.noContent().build();
    }

    @GetMapping("/admin/volunteer-applications")
    @PreAuthorize("hasAnyAuthority('ADMIN', 'SUPER_ADMIN')")
    public ApiResponse<List<AdminService.VolunteerApplicationView>> volunteerApplications(@RequestParam(required = false) String status,
                                                                                           @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size, Authentication authentication) {
        return success(admin.volunteerApplications(actor(authentication), status, page, size));
    }

    @GetMapping("/admin/counselor-applications")
    @PreAuthorize("hasAnyAuthority('ADMIN', 'SUPER_ADMIN')")
    public ApiResponse<List<AdminService.CounselorApplicationView>> counselorApplications(@RequestParam(required = false) String status,
                                                                                            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size, Authentication authentication) {
        return success(admin.counselorApplications(actor(authentication), status, page, size));
    }

    @GetMapping("/admin/reports/{reportId}")
    @PreAuthorize("hasAnyAuthority('VOLUNTEER', 'ADMIN', 'SUPER_ADMIN')")
    public ApiResponse<AdminService.ReportView> report(@PathVariable long reportId, Authentication authentication) { return success(admin.report(reportId, actor(authentication))); }

    @PostMapping("/admin/reports/{reportId}/actions")
    @PreAuthorize("hasAnyAuthority('VOLUNTEER', 'ADMIN', 'SUPER_ADMIN')")
    public ApiResponse<AdminService.ReportView> reportAction(@PathVariable long reportId, @Valid @RequestBody ActionRequest request, Authentication authentication) {
        return success(admin.reportAction(reportId, actor(authentication), request.action(), request.reason()));
    }

    @GetMapping("/admin/audit-logs")
    @PreAuthorize("hasAnyAuthority('ADMIN', 'SUPER_ADMIN')")
    public ApiResponse<List<AdminService.AuditLogView>> auditLogs(@RequestParam(required = false) Long actorId, @RequestParam(required = false) String resourceType,
                                                                  @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size, Authentication authentication) {
        return success(admin.auditLogs(actor(authentication), actorId, resourceType, page, size));
    }

    @GetMapping("/admin/identity-unlock/requests")
    @PreAuthorize("hasAuthority('SUPER_ADMIN')")
    public ApiResponse<List<AdminService.UnlockView>> unlockRequests(@RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size, Authentication authentication) {
        return success(admin.unlockRequests(actor(authentication), page, size));
    }

    private AuthenticatedUser actor(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) throw new BusinessException(AuthErrorCode.UNAUTHENTICATED, "admin endpoint without principal");
        return user;
    }
    private <T> ApiResponse<T> success(T data) { return ApiResponse.success(data, traceContext.currentTraceId().orElseGet(TraceId::generate)); }

    public record ReauthRequest(@NotBlank String password, @NotBlank String operation) { }
    public record CreateUserRequest(@Email @NotBlank String email, @NotBlank @Size(max = 50) String nickname, @NotBlank @Size(max = 500) String reason) { }
    public record ReasonRequest(@NotBlank @Size(max = 1000) String reason) { }
    public record ActionRequest(@NotBlank @Size(max = 20) String action, @NotBlank @Size(max = 1000) String reason) { }
}
