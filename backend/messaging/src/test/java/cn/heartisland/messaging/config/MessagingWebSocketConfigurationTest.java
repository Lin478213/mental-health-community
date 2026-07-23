package cn.heartisland.messaging.config;

import cn.heartisland.common.security.auth.TokenVersionResolver;
import cn.heartisland.common.security.token.AccessTokenService;
import cn.heartisland.common.web.config.CommonWebProperties;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.StompWebSocketEndpointRegistration;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MessagingWebSocketConfigurationTest {

    @Test
    void usesConfiguredOriginsForWebSocketHandshake() {
        StompEndpointRegistry registry = mock(StompEndpointRegistry.class);
        StompWebSocketEndpointRegistration endpoint = mock(StompWebSocketEndpointRegistration.class);
        when(registry.addEndpoint("/ws")).thenReturn(endpoint);

        CommonWebProperties webProperties = new CommonWebProperties();
        webProperties.setAllowedOrigins(List.of("http://localhost:8080", "http://localhost:5173"));

        new MessagingWebSocketConfiguration(mock(AccessTokenService.class),
                mock(TokenVersionResolver.class), webProperties).registerStompEndpoints(registry);

        verify(endpoint).setAllowedOriginPatterns("http://localhost:8080", "http://localhost:5173");
    }
}
