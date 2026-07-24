package cn.heartisland.messaging.controller;

import cn.heartisland.common.core.response.ApiResponse;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.common.web.error.BusinessException;
import cn.heartisland.messaging.service.MessagingService;
import cn.heartisland.messaging.service.AnonymousMessagingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class MessagingController {
    private final MessagingService messaging;
    private final AnonymousMessagingService anonymous;
    private final TraceContextView traceContext;

    public MessagingController(MessagingService messaging, AnonymousMessagingService anonymous, TraceContextView traceContext) {
        this.messaging = messaging;
        this.anonymous = anonymous;
        this.traceContext = traceContext;
    }

    @GetMapping("/conversations")
    public ApiResponse<List<MessagingService.ConversationView>> conversations(
            @RequestParam(required = false) String type, Authentication authentication) {
        if (type != null && !type.isBlank() && !"DIRECT".equalsIgnoreCase(type)) {
            throw new BusinessException(cn.heartisland.messaging.MessagingErrorCode.REQUEST_INVALID, "unsupported conversation type");
        }
        return success(messaging.conversations(actor(authentication)));
    }

    @GetMapping("/conversations/requests")
    public ApiResponse<List<MessagingService.RequestView>> requests(
            @RequestParam(required = false) String status, Authentication authentication) {
        return success(messaging.requests(actor(authentication), status));
    }

    @PostMapping("/conversations/requests")
    public ApiResponse<MessagingService.RequestView> createRequest(
            @Valid @RequestBody CreateRequest request, Authentication authentication) {
        AuthenticatedUser user = actor(authentication);
        return success(messaging.createRequest(user, request.recipientId(), request.greeting()));
    }

    @PostMapping("/conversations/requests/{requestId}/accept")
    public ApiResponse<MessagingService.ConversationView> accept(
            @PathVariable long requestId, Authentication authentication) {
        return success(messaging.accept(requestId, actor(authentication)));
    }

    @PostMapping("/conversations/requests/{requestId}/reject")
    public ResponseEntity<Void> reject(@PathVariable long requestId, Authentication authentication) {
        messaging.rejectOrCancel(requestId, actor(authentication), false);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/conversations/requests/{requestId}/cancel")
    public ResponseEntity<Void> cancel(@PathVariable long requestId, Authentication authentication) {
        messaging.rejectOrCancel(requestId, actor(authentication), true);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/conversations/{conversationId}/messages")
    public ApiResponse<List<MessagingService.MessageView>> messages(
            @PathVariable long conversationId,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "50") int limit,
            Authentication authentication) {
        return success(messaging.messages(conversationId, actor(authentication), parseCursor(cursor), limit));
    }

    @PostMapping("/conversations/{conversationId}/read")
    public ResponseEntity<Void> read(@PathVariable long conversationId, @Valid @RequestBody ReadRequest request,
                                     Authentication authentication) {
        messaging.markRead(conversationId, actor(authentication), request.seq());
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/users/{userId}/block")
    public ResponseEntity<Void> block(@PathVariable long userId, Authentication authentication) {
        messaging.block(userId, actor(authentication), true);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/users/{userId}/block")
    public ResponseEntity<Void> unblock(@PathVariable long userId, Authentication authentication) {
        messaging.block(userId, actor(authentication), false);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/messages/{messageId}/report")
    public ResponseEntity<Void> report(@PathVariable long messageId, @Valid @RequestBody ReportRequest request,
                                       Authentication authentication) {
        AuthenticatedUser user = actor(authentication);
        messaging.reportMessage(messageId, user, request.reason(), request.description());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/anonymous-greetings")
    public ApiResponse<AnonymousMessagingService.GreetingView> createAnonymousGreeting(
            @Valid @RequestBody AnonymousGreetingRequest request, Authentication authentication) {
        return success(anonymous.createGreeting(actor(authentication), request.sourceRefId(), request.greeting()));
    }

    @GetMapping("/anonymous-greetings")
    public ApiResponse<List<AnonymousMessagingService.GreetingView>> anonymousGreetings(
            @RequestParam(required = false) String status, Authentication authentication) {
        return success(anonymous.greetings(actor(authentication), status));
    }

    @PostMapping("/anonymous-greetings/{greetingId}/accept")
    public ApiResponse<AnonymousMessagingService.ConversationView> acceptAnonymousGreeting(
            @PathVariable long greetingId, Authentication authentication) {
        return success(anonymous.accept(greetingId, actor(authentication)));
    }

    @GetMapping("/anonymous-conversations/{conversationId}/messages")
    public ApiResponse<List<AnonymousMessagingService.MessageView>> anonymousMessages(
            @PathVariable long conversationId, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "50") int limit, Authentication authentication) {
        return success(anonymous.messages(conversationId, actor(authentication), parseCursor(cursor), limit));
    }

    @PostMapping("/anonymous-conversations/{conversationId}/read")
    public ResponseEntity<Void> anonymousRead(@PathVariable long conversationId, @Valid @RequestBody ReadRequest request,
                                               Authentication authentication) {
        anonymous.markRead(conversationId, actor(authentication), request.seq());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/anonymous-conversations/{conversationId}/exit")
    public ResponseEntity<Void> anonymousExit(@PathVariable long conversationId, Authentication authentication) {
        anonymous.exit(conversationId, actor(authentication));
        return ResponseEntity.noContent().build();
    }

    private AuthenticatedUser actor(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new BusinessException(AuthErrorCode.UNAUTHENTICATED, "messaging endpoint without principal");
        }
        return user;
    }

    private <T> ApiResponse<T> success(T data) {
        return ApiResponse.success(data, traceContext.currentTraceId().orElseGet(TraceId::generate));
    }

    private long parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) return Long.MAX_VALUE;
        try {
            long value = Long.parseLong(cursor);
            if (value <= 0) throw new NumberFormatException("cursor must be positive");
            return value;
        } catch (NumberFormatException ex) {
            throw new BusinessException(cn.heartisland.messaging.MessagingErrorCode.REQUEST_INVALID, "cursor");
        }
    }

    public record CreateRequest(@NotNull Long recipientId, @NotBlank @Size(max = 1000) String greeting) { }
    public record ReadRequest(long seq) { }
    public record ReportRequest(@NotBlank @Size(max = 30) String reason, @Size(max = 1000) String description) { }
    public record AnonymousGreetingRequest(long sourceRefId, @NotBlank @Size(max = 1000) String greeting) { }
}
