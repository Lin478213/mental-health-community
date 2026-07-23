package cn.heartisland.counseling.config;

import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.common.security.auth.TokenVersionResolver;
import cn.heartisland.common.security.token.AccessClaims;
import cn.heartisland.common.security.token.AccessTokenService;
import cn.heartisland.counseling.web.CounselingStompPrincipal;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import java.util.stream.Collectors;

@Configuration
@EnableWebSocketMessageBroker
public class CounselingWebSocketConfiguration implements WebSocketMessageBrokerConfigurer {
    private final AccessTokenService tokens;
    private final TokenVersionResolver versions;

    public CounselingWebSocketConfiguration(AccessTokenService tokens, TokenVersionResolver versions) {
        this.tokens = tokens;
        this.versions = versions;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws").setAllowedOriginPatterns("http://localhost:5173");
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
                StompHeaderAccessor accessor = StompHeaderAccessor.wrap(message);
                StompCommand command = accessor.getCommand();
                if (StompCommand.CONNECT.equals(command)) {
                    authenticate(accessor);
                } else if (StompCommand.SEND.equals(command) || StompCommand.SUBSCRIBE.equals(command)) {
                    if (!(accessor.getUser() instanceof org.springframework.security.core.Authentication)) {
                        throw new IllegalStateException("STOMP command without authentication");
                    }
                }
                return MessageBuilder.createMessage(message.getPayload(), accessor.getMessageHeaders());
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
        AuthenticatedUser user = new AuthenticatedUser(claims.userId(), snapshot.roles(), snapshot.tokenVersion(), snapshot.mustChangePassword());
        var authorities = snapshot.roles().stream().map(SimpleGrantedAuthority::new).collect(Collectors.toList());
        accessor.setUser(new UsernamePasswordAuthenticationToken(new CounselingStompPrincipal(user), null, authorities));
    }
}
