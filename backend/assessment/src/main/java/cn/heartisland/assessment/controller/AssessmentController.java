package cn.heartisland.assessment.controller;

import cn.heartisland.assessment.service.AssessmentService;
import cn.heartisland.assessment.service.AssessmentInterpretationDispatcher;
import cn.heartisland.assessment.service.ScaleCatalog;
import cn.heartisland.common.core.response.ApiResponse;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.common.web.error.BusinessException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
public class AssessmentController {
    private final AssessmentService assessments;
    private final AssessmentInterpretationDispatcher interpretationDispatcher;
    private final TraceContextView traceContext;

    public AssessmentController(AssessmentService assessments,
                                AssessmentInterpretationDispatcher interpretationDispatcher,
                                TraceContextView traceContext) {
        this.assessments = assessments;
        this.interpretationDispatcher = interpretationDispatcher;
        this.traceContext = traceContext;
    }

    @GetMapping("/assessments/scales")
    public ApiResponse<List<ScaleCatalog.ScaleDefinition>> scales(Authentication authentication) {
        actor(authentication);
        return success(assessments.scales());
    }

    @GetMapping("/assessments/scales/{code}")
    public ApiResponse<ScaleCatalog.ScaleDefinition> scale(@PathVariable String code, Authentication authentication) {
        actor(authentication);
        return success(assessments.scale(code));
    }

    @PostMapping("/assessments/submissions")
    public ApiResponse<AssessmentService.ResultView> submit(
            @Valid @RequestBody SubmissionRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            Authentication authentication) {
        AuthenticatedUser actor = actor(authentication);
        AssessmentService.ResultView scored = assessments.submit(actor, request.scaleCode(), request.scaleVersion(),
                request.answers(), idempotencyKey);
        if ("PENDING".equals(scored.interpretationStatus())) {
            interpretationDispatcher.dispatch(Long.parseLong(scored.id()), actor);
        }
        return success(scored);
    }

    @GetMapping("/assessments/results")
    public ApiResponse<List<AssessmentService.ResultSummaryView>> history(
            @RequestParam(defaultValue = "20") int limit, Authentication authentication) {
        return success(assessments.history(actor(authentication), limit));
    }

    @GetMapping("/assessments/results/{resultId}")
    public ApiResponse<AssessmentService.ResultView> result(@PathVariable long resultId,
                                                             Authentication authentication) {
        return success(assessments.result(resultId, actor(authentication)));
    }

    @PostMapping("/assessments/results/{resultId}/interpretation")
    public ApiResponse<AssessmentService.ResultView> interpret(@PathVariable long resultId,
                                                                Authentication authentication) {
        return success(assessments.interpret(resultId, actor(authentication)));
    }

    @DeleteMapping("/assessments/results/{resultId}")
    public ResponseEntity<Void> delete(@PathVariable long resultId, Authentication authentication) {
        assessments.delete(resultId, actor(authentication));
        return ResponseEntity.noContent().build();
    }

    private AuthenticatedUser actor(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new BusinessException(AuthErrorCode.UNAUTHENTICATED, "assessment endpoint without principal");
        }
        return user;
    }

    private <T> ApiResponse<T> success(T data) {
        return ApiResponse.success(data, traceContext.currentTraceId().orElseGet(TraceId::generate));
    }

    public record SubmissionRequest(
            @NotBlank @Size(max = 20) String scaleCode,
            @NotBlank @Size(max = 30) String scaleVersion,
            @NotEmpty @Size(max = 9) Map<@NotBlank @Size(max = 30) String, @NotNull Integer> answers) { }
}
