package cn.heartisland.messaging.controller;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.messaging.service.AnonymousMessagingService;
import cn.heartisland.messaging.service.MessagingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Controller;

import java.security.Principal;
import java.time.Instant;

@Controller
public class MessagingStompController {
    private final MessagingService direct;
    private final AnonymousMessagingService anonymous;
    private final TraceContextView traceContext;
    private final SimpMessagingTemplate broker;

    public MessagingStompController(MessagingService direct, AnonymousMessagingService anonymous,
                                    TraceContextView traceContext, SimpMessagingTemplate broker) {
        this.direct = direct;
        this.anonymous = anonymous;
        this.traceContext = traceContext;
        this.broker = broker;
    }

    @MessageMapping("/conversations/{conversationId}/messages")
    public void directMessage(@DestinationVariable long conversationId, @Valid MessageRequest request,
                              Principal principal) {
        AuthenticatedUser actor = actor(principal);
        MessagingService.MessageView message = direct.send(conversationId, actor,
                request == null ? null : request.clientMessageId(), request == null ? null : request.content());
        DirectMessageEvent event = new DirectMessageEvent(message.id(), message.clientMessageId(),
                Long.toString(conversationId), message.senderId(), message.body(), message.sentAt(), traceId());
        sendToUser(actor.userId(), "/queue/messages", event);
        long other = direct.otherParticipantId(conversationId, actor);
        if (other != actor.userId()) sendToUser(other, "/queue/messages", event);
    }

    @MessageMapping("/anonymous/{conversationId}/messages")
    public void anonymousMessage(@DestinationVariable long conversationId, @Valid MessageRequest request,
                                  Principal principal) {
        AuthenticatedUser actor = actor(principal);
        AnonymousMessagingService.MessageView message = anonymous.send(conversationId, actor,
                request == null ? null : request.clientMessageId(), request == null ? null : request.content());
        AnonymousMessageEvent event = new AnonymousMessageEvent(message.id(), message.clientMessageId(),
                Long.toString(conversationId), message.senderParticipantId(), message.body(), message.sentAt(), traceId());
        sendToUser(actor.userId(), "/queue/messages", event);
        long other = anonymous.otherParticipantUserId(conversationId, actor);
        if (other != actor.userId()) sendToUser(other, "/queue/messages", event);
    }

    private void sendToUser(long userId, String destination, Object event) {
        broker.convertAndSendToUser(Long.toString(userId), destination, event);
    }

    private AuthenticatedUser actor(Principal principal) {
        if (!(principal instanceof org.springframework.security.core.Authentication authentication)
                || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new IllegalStateException("STOMP message without authenticated principal");
        }
        return user;
    }

    private String traceId() {
        return traceContext.currentTraceId().orElseGet(TraceId::generate).value();
    }

    public record MessageRequest(@NotBlank @Size(max = 36) String clientMessageId,
                                 @NotBlank @Size(max = 5000) String content) { }

    public record DirectMessageEvent(String messageId, String clientMessageId, String conversationId,
                                     long senderId, String content, Instant createdAt, String traceId) { }

    public record AnonymousMessageEvent(String messageId, String clientMessageId, String conversationId,
                                        long senderParticipantId, String content, Instant createdAt, String traceId) { }
}
