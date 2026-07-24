package cn.heartisland.messaging.controller;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.messaging.service.AnonymousMessagingService;
import cn.heartisland.messaging.service.MessagingService;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.security.Principal;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.eq;

class MessagingStompControllerTest {
    private static final Instant SENT_AT = Instant.parse("2026-07-23T12:00:00Z");
    private final MessagingService direct = mock(MessagingService.class);
    private final AnonymousMessagingService anonymous = mock(AnonymousMessagingService.class);
    private final TraceContextView traceContext = mock(TraceContextView.class);
    private final SimpMessagingTemplate broker = mock(SimpMessagingTemplate.class);
    private final MessagingStompController controller = new MessagingStompController(direct, anonymous,
            traceContext, broker);

    @Test
    void directMessagePersistsOnceAndRoutesToBothParticipants() {
        AuthenticatedUser actor = user(11L);
        Principal principal = authentication(actor);
        MessagingService.MessageView message = new MessagingService.MessageView("101", 11L, "client-1", 1,
                "hello", SENT_AT);
        when(direct.send(22L, actor, "client-1", "hello")).thenReturn(message);
        when(direct.otherParticipantId(22L, actor)).thenReturn(12L);
        when(traceContext.currentTraceId()).thenReturn(Optional.of(TraceId.of("0123456789abcdef0123456789abcdef")));

        controller.directMessage(22L, new MessagingStompController.MessageRequest("client-1", "hello"), principal);

        verify(direct).send(22L, actor, "client-1", "hello");
        verify(broker).convertAndSendToUser("11", "/queue/messages",
                new MessagingStompController.DirectMessageEvent("101", "client-1", "22", 11L,
                        "hello", SENT_AT, "0123456789abcdef0123456789abcdef"));
        verify(broker).convertAndSendToUser("12", "/queue/messages",
                new MessagingStompController.DirectMessageEvent("101", "client-1", "22", 11L,
                        "hello", SENT_AT, "0123456789abcdef0123456789abcdef"));
    }

    @Test
    void anonymousMessageRoutesOpaqueParticipantEventWithoutUserIdentity() {
        AuthenticatedUser actor = user(11L);
        Principal principal = authentication(actor);
        AnonymousMessagingService.MessageView message = new AnonymousMessagingService.MessageView("201", 31L,
                "client-2", 1, "hello", SENT_AT);
        when(anonymous.send(32L, actor, "client-2", "hello")).thenReturn(message);
        when(anonymous.otherParticipantUserId(32L, actor)).thenReturn(12L);
        when(traceContext.currentTraceId()).thenReturn(Optional.empty());

        controller.anonymousMessage(32L, new MessagingStompController.MessageRequest("client-2", "hello"), principal);

        verify(anonymous).send(32L, actor, "client-2", "hello");
        verify(broker).convertAndSendToUser(eq("12"), eq("/queue/messages"),
                org.mockito.ArgumentMatchers.argThat(value -> value instanceof MessagingStompController.AnonymousMessageEvent event
                        && event.messageId().equals("201")
                        && event.conversationId().equals("32")
                        && event.senderParticipantId() == 31L
                        && event.traceId() != null));
    }

    private static AuthenticatedUser user(long id) {
        return new AuthenticatedUser(id, Set.of("USER"), 1L, false);
    }

    private static Principal authentication(AuthenticatedUser user) {
        return new UsernamePasswordAuthenticationToken(user, null);
    }
}
