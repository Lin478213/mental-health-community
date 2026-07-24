package cn.heartisland.moderation.controller;

import cn.heartisland.common.core.response.ApiResponse;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.common.web.error.BusinessException;
import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.moderation.service.ModerationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
public class ModerationController {
    private final ModerationService moderation;
    private final TraceContextView traceContext;

    public ModerationController(ModerationService moderation, TraceContextView traceContext) {
        this.moderation = moderation;
        this.traceContext = traceContext;
    }

    @PostMapping("/reports")
    public ApiResponse<ModerationService.ReportView> report(@Valid @RequestBody ReportRequest request, Authentication authentication) {
        AuthenticatedUser actor = actor(authentication);
        return success(moderation.report(actor.userId(), actor.roles(), request.targetType(), request.targetId(), request.reasonCode(), request.description()));
    }

    @GetMapping("/moderation/queue")
    public ApiResponse<List<ModerationService.CaseView>> queue(@RequestParam(required = false) String status, Authentication authentication) {
        AuthenticatedUser actor = actor(authentication);
        return success(moderation.queue(status, actor.roles()));
    }

    @GetMapping("/moderation/items/{caseId}")
    public ApiResponse<ModerationService.CaseDetail> item(@PathVariable long caseId, Authentication authentication) {
        AuthenticatedUser actor = actor(authentication);
        return success(moderation.caseDetail(caseId, actor.roles()));
    }

    @PostMapping("/moderation/items/{caseId}/actions")
    public ApiResponse<ModerationService.CaseView> action(@PathVariable long caseId, @Valid @RequestBody ActionRequest request,
                                                           Authentication authentication) {
        return success(moderation.action(caseId, actor(authentication), request.action(), request.reason()));
    }

    @PostMapping("/moderation/users/{userId}/mute")
    public ResponseEntity<Void> mute(@PathVariable long userId, @Valid @RequestBody MuteRequest request, Authentication authentication) {
        moderation.mute(userId, actor(authentication), request.hours(), request.reason());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/moderation/users/{userId}/ban")
    public ResponseEntity<Void> ban(@PathVariable long userId, @Valid @RequestBody ReasonRequest request, Authentication authentication) {
        moderation.ban(userId, actor(authentication), request.reason());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/crisis-events")
    public ApiResponse<List<ModerationService.CrisisView>> crises(@RequestParam(required = false) String status, Authentication authentication) {
        return success(moderation.crises(status, actor(authentication).roles()));
    }

    @PostMapping("/crisis-events/{eventId}/notes")
    public ApiResponse<ModerationService.CrisisView> note(@PathVariable long eventId, @Valid @RequestBody CrisisNoteRequest request,
                                                          Authentication authentication) {
        AuthenticatedUser actor = actor(authentication);
        return success(moderation.addNote(eventId, actor, request.content(), request.escalate()));
    }

    @PostMapping("/identity-unlock/requests")
    public ApiResponse<ModerationService.UnlockRequestView> requestUnlock(@Valid @RequestBody UnlockRequest request,
                                                                            Authentication authentication) {
        AuthenticatedUser actor = actor(authentication);
        return success(moderation.requestUnlock(actor, request.crisisEventId(), request.reason()));
    }

    @GetMapping("/identity-unlock/requests/{requestId}")
    public ApiResponse<ModerationService.UnlockRequestView> unlockRequest(@PathVariable long requestId, Authentication authentication) {
        return success(moderation.unlockRequest(requestId, actor(authentication)));
    }

    @PostMapping("/identity-unlock/requests/{requestId}/approve")
    public ApiResponse<ModerationService.UnlockRequestView> approveUnlock(@PathVariable long requestId,
                                                                           @Valid @RequestBody ApproveUnlockRequest request,
                                                                           Authentication authentication) {
        AuthenticatedUser actor = actor(authentication);
        return success(moderation.approveUnlock(requestId, actor, request.reauthToken(), request.note()));
    }

    @PostMapping("/identity-unlock/requests/{requestId}/view")
    public ApiResponse<ModerationService.IdentityView> viewUnlock(@PathVariable long requestId, Authentication authentication) {
        return success(moderation.viewUnlock(requestId, actor(authentication)));
    }

    private AuthenticatedUser actor(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user))
            throw new BusinessException(AuthErrorCode.UNAUTHENTICATED, "moderation endpoint without principal");
        return user;
    }

    private <T> ApiResponse<T> success(T data) {
        return ApiResponse.success(data, traceContext.currentTraceId().orElseGet(TraceId::generate));
    }

    public record ReportRequest(@NotBlank @Size(max = 30) String targetType, long targetId,
                                @NotBlank @Size(max = 30) String reasonCode, @Size(max = 1000) String description) { }
    public record ActionRequest(@NotBlank String action, @NotBlank @Size(max = 1000) String reason) { }
    public record MuteRequest(int hours, @NotBlank @Size(max = 1000) String reason) { }
    public record ReasonRequest(@NotBlank @Size(max = 1000) String reason) { }
    public record CrisisNoteRequest(@NotBlank @Size(max = 2000) String content, boolean escalate) { }
    public record UnlockRequest(long crisisEventId, @NotBlank @Size(max = 1000) String reason) { }
    public record ApproveUnlockRequest(@NotBlank String reauthToken, @Size(max = 1000) String note) { }
}
