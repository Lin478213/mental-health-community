package cn.heartisland.counseling.controller;

import cn.heartisland.common.core.response.ApiResponse;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.common.web.error.BusinessException;
import cn.heartisland.counseling.service.ConsultationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class ConsultationController {
    private final ConsultationService consultation;
    private final TraceContextView traceContext;

    public ConsultationController(ConsultationService consultation, TraceContextView traceContext) {
        this.consultation = consultation;
        this.traceContext = traceContext;
    }

    @PostMapping("/appointments/{appointmentId}/start")
    public ApiResponse<ConsultationService.SessionView> start(@PathVariable long appointmentId, Authentication authentication) {
        return success(consultation.start(appointmentId, actor(authentication)));
    }

    @PostMapping("/appointments/{appointmentId}/complete")
    public ApiResponse<ConsultationService.SessionView> complete(@PathVariable long appointmentId,
                                                                  @Valid @RequestBody CompleteRequest request,
                                                                  Authentication authentication) {
        return success(consultation.complete(appointmentId, actor(authentication), request.summary()));
    }

    @GetMapping("/appointments/{appointmentId}/record")
    public ApiResponse<ConsultationService.RecordView> record(@PathVariable long appointmentId,
                                                               Authentication authentication) {
        return success(consultation.record(appointmentId, actor(authentication)));
    }

    @PostMapping("/appointments/{appointmentId}/review")
    public ApiResponse<ConsultationService.ReviewView> review(@PathVariable long appointmentId,
                                                               @Valid @RequestBody ReviewRequest request,
                                                               Authentication authentication) {
        return success(consultation.review(appointmentId, actor(authentication), request.rating(), request.content()));
    }

    @PostMapping("/reviews/{reviewId}/reply")
    public ApiResponse<ConsultationService.ReviewView> reply(@PathVariable long reviewId,
                                                              @Valid @RequestBody ReplyRequest request,
                                                              Authentication authentication) {
        return success(consultation.reply(reviewId, actor(authentication), request.reply()));
    }

    private AuthenticatedUser actor(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new BusinessException(AuthErrorCode.UNAUTHENTICATED, "consultation endpoint without principal");
        }
        return user;
    }

    private <T> ApiResponse<T> success(T data) {
        return ApiResponse.success(data, traceContext.currentTraceId().orElseGet(TraceId::generate));
    }

    public record CompleteRequest(@NotBlank @Size(max = 5000) String summary) { }
    public record ReviewRequest(int rating, @Size(max = 2000) String content) { }
    public record ReplyRequest(@NotBlank @Size(max = 2000) String reply) { }
}
