package cn.heartisland.messaging.config;

import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.common.security.auth.TokenVersionResolver;
import cn.heartisland.common.security.token.AccessClaims;
import cn.heartisland.common.security.token.AccessTokenService;
import cn.heartisland.common.web.config.CommonWebProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Configuration
@EnableWebSocketMessageBroker
public class MessagingWebSocketConfiguration implements WebSocketMessageBrokerConfigurer {
    private static final Logger log = LoggerFactory.getLogger(MessagingWebSocketConfiguration.class);
    private static final Pattern DIRECT_SEND = Pattern.compile("/app/conversations/[1-9][0-9]*/messages");
    private static final Pattern ANONYMOUS_SEND = Pattern.compile("/app/anonymous/[1-9][0-9]*/messages");
    private static final Pattern CONSULTATION_SEND = Pattern.compile("/app/consultations/[1-9][0-9]*/messages");
    private static final Set<String> USER_QUEUES = Set.of(
            "/user/queue/messages", "/user/queue/notifications", "/user/queue/appointments",
            "/user/queue/consultations");

    private final AccessTokenService tokens;
    private final TokenVersionResolver versions;
    private final CommonWebProperties webProperties;

    public MessagingWebSocketConfiguration(AccessTokenService tokens, TokenVersionResolver versions,
                                           CommonWebProperties webProperties) {
        this.tokens = tokens;
        this.versions = versions;
        this.webProperties = webProperties;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws").setAllowedOriginPatterns(
                webProperties.getAllowedOrigins().toArray(String[]::new));
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/queue", "/topic");
        registry.setApplicationDestinationPrefixes("/app");
        registry.setUserDestinationPrefix("/user");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
                if (accessor == null) {
                    accessor = StompHeaderAccessor.wrap(message);
                }
                StompCommand command = accessor.getCommand();
                try {
                    if (StompCommand.CONNECT.equals(command)) {
                        authenticate(accessor);
                    } else if (StompCommand.SEND.equals(command)) {
                        requireAuthenticated(accessor);
                        requireDestination(accessor.getDestination(), DIRECT_SEND, ANONYMOUS_SEND, CONSULTATION_SEND);
                    } else if (StompCommand.SUBSCRIBE.equals(command)) {
                        requireAuthenticated(accessor);
                        if (!USER_QUEUES.contains(accessor.getDestination())) {
                            throw new IllegalStateException("STOMP subscription destination is not allowed");
                        }
                    }
                } catch (IllegalStateException ex) {
                    log.warn("Rejected STOMP {} command: {}", command, ex.getMessage());
                    throw ex;
                }
                // Keep the original message so StompSubProtocolHandler can persist the
                // CONNECT principal in the WebSocket session for later frames.
                return message;
            }
        });
    }

    private void authenticate(StompHeaderAccessor accessor) {
        String header = accessor.getFirstNativeHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw new IllegalStateException("missing STOMP bearer token");
        }
        AccessClaims claims = tokens.verifyWithoutVersion(header.substring(7).trim());
        TokenVersionResolver.Snapshot snapshot = versions.lookup(claims.userId());
        if (snapshot == null || !snapshot.enabled() || snapshot.tokenVersion() != claims.tokenVersion()) {
            throw new IllegalStateException("revoked STOMP token");
        }
        AuthenticatedUser user = new AuthenticatedUser(claims.userId(), snapshot.roles(),
                snapshot.tokenVersion(), snapshot.mustChangePassword());
        List<SimpleGrantedAuthority> authorities = snapshot.roles().stream()
                .map(SimpleGrantedAuthority::new).collect(Collectors.toList());
        accessor.setUser(new UsernamePasswordAuthenticationToken(user, null, authorities));
    }

    private static void requireAuthenticated(StompHeaderAccessor accessor) {
        if (!(accessor.getUser() instanceof org.springframework.security.core.Authentication authentication)
                || !(authentication.getPrincipal() instanceof AuthenticatedUser)) {
            throw new IllegalStateException("STOMP command without authentication");
        }
    }

    private static void requireDestination(String destination, Pattern... allowed) {
        if (destination == null || List.of(allowed).stream().noneMatch(pattern -> pattern.matcher(destination).matches())) {
            throw new IllegalStateException("STOMP send destination is not allowed");
        }
    }
}
