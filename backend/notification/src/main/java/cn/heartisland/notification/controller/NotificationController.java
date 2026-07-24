package cn.heartisland.notification.controller;

import cn.heartisland.common.core.response.ApiResponse;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.common.web.error.BusinessException;
import cn.heartisland.notification.service.NotificationService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class NotificationController {
    private final NotificationService notifications;
    private final TraceContextView traceContext;

    public NotificationController(NotificationService notifications, TraceContextView traceContext) {
        this.notifications = notifications;
        this.traceContext = traceContext;
    }

    @GetMapping("/notifications")
    public ApiResponse<List<NotificationService.NotificationView>> list(
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "false") boolean unreadOnly,
            Authentication authentication) {
        return success(notifications.list(actor(authentication), parseCursor(cursor), limit, unreadOnly));
    }

    @GetMapping("/notifications/unread-count")
    public ApiResponse<Long> unreadCount(Authentication authentication) {
        return success(notifications.unreadCount(actor(authentication)));
    }

    @PostMapping("/notifications/{notificationId}/read")
    public ResponseEntity<Void> markRead(@PathVariable long notificationId, Authentication authentication) {
        notifications.markRead(notificationId, actor(authentication));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/notifications/read-all")
    public ResponseEntity<Void> markAllRead(Authentication authentication) {
        notifications.markAllRead(actor(authentication));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/notifications/{notificationId}/target")
    public ApiResponse<NotificationService.TargetView> target(@PathVariable long notificationId,
                                                               Authentication authentication) {
        return success(notifications.target(notificationId, actor(authentication)));
    }

    private AuthenticatedUser actor(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new BusinessException(AuthErrorCode.UNAUTHENTICATED, "notification endpoint without principal");
        }
        return user;
    }

    private long parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) return Long.MAX_VALUE;
        try {
            long value = Long.parseLong(cursor);
            if (value <= 0) throw new NumberFormatException("cursor must be positive");
            return value;
        } catch (NumberFormatException ex) {
            throw new BusinessException(cn.heartisland.notification.NotificationErrorCode.INVALID_REQUEST, "cursor");
        }
    }

    private <T> ApiResponse<T> success(T data) {
        return ApiResponse.success(data, traceContext.currentTraceId().orElseGet(TraceId::generate));
    }
}
