package cn.heartisland.counseling.controller;

import cn.heartisland.counseling.service.ConsultationService;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Controller;

import java.security.Principal;

@Controller
public class ConsultationStompController {
    private final ConsultationService consultation;
    private final SimpMessagingTemplate messaging;

    public ConsultationStompController(ConsultationService consultation, SimpMessagingTemplate messaging) {
        this.consultation = consultation;
        this.messaging = messaging;
    }

    @MessageMapping("/consultations/{appointmentId}/messages")
    public void message(@DestinationVariable long appointmentId, MessageRequest request, Principal principal) {
        if (!(principal instanceof org.springframework.security.core.Authentication authentication)
                || !(authentication.getPrincipal() instanceof cn.heartisland.common.security.auth.AuthenticatedUser user)) {
            throw new IllegalStateException("consultation STOMP message without authenticated principal");
        }
        ConsultationService.MessageView event = consultation.sendMessage(appointmentId, user,
                request == null ? null : request.clientMessageId(), request == null ? null : request.content());
        messaging.convertAndSendToUser(Long.toString(consultation.otherParticipantId(appointmentId, user)),
                "/queue/consultations", event);
    }

    public record MessageRequest(String clientMessageId, String content) { }
}
