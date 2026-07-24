package cn.heartisland.user.controller;

import cn.heartisland.common.core.response.ApiResponse;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.user.UserException;
import cn.heartisland.user.entity.VolunteerApplication;
import cn.heartisland.user.service.VolunteerApplicationService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/users/me/volunteer-application")
public class VolunteerApplicationController {
    private final VolunteerApplicationService applications;
    private final TraceContextView traceContext;

    public VolunteerApplicationController(VolunteerApplicationService applications, TraceContextView traceContext) {
        this.applications = applications;
        this.traceContext = traceContext;
    }

    @GetMapping
    public ApiResponse<VolunteerApplicationView> get(Authentication authentication) {
        long applicantId = actor(authentication).userId();
        return success(VolunteerApplicationView.from(applications.getForApplicant(applicantId)));
    }

    @PostMapping
    public ApiResponse<VolunteerApplicationView> submit(@RequestBody SubmitRequest request,
                                                         Authentication authentication) {
        long applicantId = actor(authentication).userId();
        return success(VolunteerApplicationView.from(applications.submit(applicantId, request.statement())));
    }

    private ApiResponse<VolunteerApplicationView> success(VolunteerApplicationView view) {
        return ApiResponse.success(view, traceContext.currentTraceId().orElseGet(TraceId::generate));
    }

    static AuthenticatedUser actor(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new UserException(AuthErrorCode.UNAUTHENTICATED, "volunteer application without principal");
        }
        return user;
    }

    public record SubmitRequest(@NotBlank @Size(max = 5000) String statement) { }
    public record VolunteerApplicationView(String id, String applicantId, String statement, String status,
                                            String reviewNote, String reviewedAt, String createdAt, String updatedAt) {
        static VolunteerApplicationView from(VolunteerApplication application) {
            return new VolunteerApplicationView(Long.toString(application.id()), Long.toString(application.applicantId()),
                    application.statement(), application.status().name(), application.reviewNote(),
                    application.reviewedAt() == null ? null : application.reviewedAt().toString(),
                    application.createdAt().toString(), application.updatedAt().toString());
        }
    }
}
