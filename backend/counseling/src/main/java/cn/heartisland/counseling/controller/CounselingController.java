package cn.heartisland.counseling.controller;

import cn.heartisland.common.core.response.ApiResponse;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.common.web.error.BusinessException;
import cn.heartisland.counseling.CounselingErrorCode;
import cn.heartisland.counseling.CounselingException;
import cn.heartisland.counseling.service.CounselingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

@RestController
public class CounselingController {
    private final CounselingService counseling;
    private final TraceContextView traceContext;

    public CounselingController(CounselingService counseling, TraceContextView traceContext) {
        this.counseling = counseling;
        this.traceContext = traceContext;
    }

    @GetMapping("/counselors/applications/me")
    public ApiResponse<CounselingService.ApplicationView> application(Authentication authentication) {
        return success(counseling.getApplication(actor(authentication).userId()));
    }

    @PostMapping("/counselors/applications")
    public ApiResponse<CounselingService.ApplicationView> submit(@Valid @RequestBody ApplicationRequest request,
                                                                   Authentication authentication) {
        return success(counseling.submitApplication(actor(authentication), request.realName(), request.introduction(),
                request.credentialFileIds(), request.expertiseCodes()));
    }

    @GetMapping("/counselors")
    public ApiResponse<List<CounselingService.ProfileView>> profiles(@RequestParam(required = false) String specialty,
                                                                       @RequestParam(defaultValue = "1") int page,
                                                                       @RequestParam(defaultValue = "20") int size) {
        return success(counseling.profiles(specialty, page, size));
    }

    @GetMapping("/counselors/{counselorId}")
    public ApiResponse<CounselingService.ProfileView> profile(@PathVariable long counselorId) {
        return success(counseling.profile(counselorId));
    }

    @PatchMapping("/counselors/me/profile")
    public ApiResponse<CounselingService.ProfileView> updateProfile(@Valid @RequestBody ProfileRequest request,
                                                                      Authentication authentication) {
        return success(counseling.updateProfile(actor(authentication), request.introduction(), request.expertiseCodes()));
    }

    @PostMapping("/schedules/rules")
    public ApiResponse<CounselingService.RuleView> addRule(@Valid @RequestBody RuleRequest request,
                                                            Authentication authentication) {
        return success(counseling.addRule(actor(authentication), request.weekday(), parseTime(request.startTime()),
                parseTime(request.endTime()), parseDate(request.effectiveFrom()), optionalDate(request.effectiveTo())));
    }

    @PatchMapping("/schedules/rules/{ruleId}")
    public ApiResponse<CounselingService.RuleView> updateRule(@PathVariable long ruleId,
                                                               @Valid @RequestBody UpdateRuleRequest request,
                                                               Authentication authentication) {
        return success(counseling.updateRule(actor(authentication), ruleId, parseTime(request.startTime()),
                parseTime(request.endTime()), optionalDate(request.effectiveTo()), request.enabled()));
    }

    @PostMapping("/schedules/overrides")
    public ApiResponse<CounselingService.OverrideView> addOverride(@Valid @RequestBody OverrideRequest request,
                                                                    Authentication authentication) {
        return success(counseling.addOverride(actor(authentication), parseDate(request.slotDate()), parseTime(request.startTime()),
                parseTime(request.endTime()), parseOverride(request.action())));
    }

    @GetMapping("/counselors/{counselorId}/slots")
    public ApiResponse<List<CounselingService.SlotView>> slots(@PathVariable long counselorId,
                                                                @RequestParam(required = false) String from,
                                                                @RequestParam(required = false) String to) {
        return success(counseling.slots(counselorId, optionalDate(from), optionalDate(to)));
    }

    @PostMapping("/appointments")
    public ApiResponse<CounselingService.AppointmentView> submitAppointment(
            @Valid @RequestBody AppointmentRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            Authentication authentication) {
        return success(counseling.submitAppointment(actor(authentication), request.counselorId(), request.slotId(),
                request.clientNote(), idempotencyKey));
    }

    @GetMapping("/appointments")
    public ApiResponse<List<CounselingService.AppointmentView>> appointments(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            Authentication authentication) {
        return success(counseling.appointments(actor(authentication), status, page, size));
    }

    @GetMapping("/appointments/{appointmentId}")
    public ApiResponse<CounselingService.AppointmentView> appointment(@PathVariable long appointmentId,
                                                                        Authentication authentication) {
        return success(counseling.appointment(appointmentId, actor(authentication)));
    }

    @PostMapping("/appointments/{appointmentId}/accept")
    public ApiResponse<CounselingService.AppointmentView> accept(@PathVariable long appointmentId,
                                                                  @RequestBody(required = false) ActionNoteRequest request,
                                                                  Authentication authentication) {
        return success(counseling.acceptAppointment(appointmentId, actor(authentication), request == null ? null : request.note()));
    }

    @PostMapping("/appointments/{appointmentId}/reject")
    public ApiResponse<CounselingService.AppointmentView> reject(@PathVariable long appointmentId,
                                                                  @RequestBody(required = false) ActionNoteRequest request,
                                                                  Authentication authentication) {
        return success(counseling.rejectAppointment(appointmentId, actor(authentication), request == null ? null : request.note()));
    }

    @PostMapping("/appointments/{appointmentId}/cancel")
    public ApiResponse<CounselingService.AppointmentView> cancel(@PathVariable long appointmentId,
                                                                  Authentication authentication) {
        return success(counseling.cancelAppointment(appointmentId, actor(authentication)));
    }

    @PostMapping("/admin/counselor-applications/{applicationId}/actions")
    public ApiResponse<CounselingService.ApplicationView> review(@PathVariable long applicationId,
                                                                   @Valid @RequestBody ReviewRequest request,
                                                                   Authentication authentication) {
        return success(counseling.reviewApplication(applicationId, actor(authentication),
                parseReview(request.action()), request.reviewNote()));
    }

    private AuthenticatedUser actor(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new BusinessException(AuthErrorCode.UNAUTHENTICATED, "counseling endpoint without principal");
        }
        return user;
    }

    private <T> ApiResponse<T> success(T data) {
        return ApiResponse.success(data, traceContext.currentTraceId().orElseGet(TraceId::generate));
    }

    private static LocalDate parseDate(String value) {
        try { return LocalDate.parse(value); }
        catch (Exception e) { throw new CounselingException(CounselingErrorCode.INVALID_REQUEST, "date"); }
    }

    private static LocalDate optionalDate(String value) { return value == null || value.isBlank() ? null : parseDate(value); }

    private static LocalTime parseTime(String value) {
        try { return LocalTime.parse(value); }
        catch (Exception e) { throw new CounselingException(CounselingErrorCode.INVALID_REQUEST, "time"); }
    }

    private static CounselingService.OverrideAction parseOverride(String value) {
        try { return CounselingService.OverrideAction.valueOf(value.trim().toUpperCase()); }
        catch (Exception e) { throw new CounselingException(CounselingErrorCode.INVALID_REQUEST, "override action"); }
    }

    private static CounselingService.ReviewAction parseReview(String value) {
        try { return CounselingService.ReviewAction.valueOf(value.trim().toUpperCase()); }
        catch (Exception e) { throw new CounselingException(CounselingErrorCode.INVALID_REQUEST, "review action"); }
    }

    public record ApplicationRequest(@NotBlank @Size(max = 100) String realName,
                                     @NotBlank @Size(max = 2000) String introduction,
                                     @NotEmpty @Size(max = 10) List<Long> credentialFileIds,
                                     @NotEmpty @Size(max = 8) List<String> expertiseCodes) { }
    public record ProfileRequest(@NotBlank @Size(max = 2000) String introduction,
                                 @NotEmpty @Size(max = 8) List<String> expertiseCodes) { }
    public record RuleRequest(int weekday, @NotBlank String startTime, @NotBlank String endTime,
                              @NotBlank String effectiveFrom, String effectiveTo) { }
    public record UpdateRuleRequest(@NotBlank String startTime, @NotBlank String endTime, String effectiveTo,
                                    boolean enabled) { }
    public record OverrideRequest(@NotBlank String slotDate, @NotBlank String startTime,
                                  @NotBlank String endTime, @NotBlank String action) { }
    public record ReviewRequest(@NotBlank String action, @NotBlank @Size(max = 1000) String reviewNote) { }
    public record AppointmentRequest(long counselorId, long slotId, @Size(max = 1000) String clientNote) { }
    public record ActionNoteRequest(@Size(max = 1000) String note) { }
}
