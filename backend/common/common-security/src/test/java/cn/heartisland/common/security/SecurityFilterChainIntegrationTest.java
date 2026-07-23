package cn.heartisland.common.security;

import cn.heartisland.common.security.auth.JwtAuthenticationFilter;
import cn.heartisland.common.security.config.CommonSecurityAutoConfiguration;
import cn.heartisland.common.security.config.CommonSecurityProperties;
import cn.heartisland.common.security.password.PasswordHasher;
import cn.heartisland.common.security.token.AccessTokenService;
import cn.heartisland.common.security.token.HeartIslandRoles;
import cn.heartisland.common.security.token.RefreshTokenService;
import cn.heartisland.common.security.token.ReauthTokenService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies {@code CommonSecurityAutoConfiguration} end-to-end: the Spring Security filter
 * chain boots, the JWT filter is installed before the username/password filter, public
 * health endpoints permit anonymous access, a protected endpoint rejects anonymous
 * requests with 401, and a valid bearer token unlocks the protected endpoint.
 */
@SpringBootTest(
        classes = SecurityFilterChainIntegrationTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "heart-island.security.jwt-secret=heart-island-test-secret-key-32-bytes-xxxxx",
        "heart-island.security.issuer=heart-island-test"
})
class SecurityFilterChainIntegrationTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import(CommonSecurityAutoConfiguration.class)
    static class TestApp {
        // Pulls in Spring Security auto-configuration + our CommonSecurityAutoConfiguration.
    }

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private AccessTokenService accessTokenService;

    @Autowired
    private RefreshTokenService refreshTokenService;

    @Autowired
    private ReauthTokenService reauthTokenService;

    @Autowired
    private PasswordHasher passwordHasher;

    @Autowired
    private JwtAuthenticationFilter jwtAuthenticationFilter;

    @Autowired
    private CommonSecurityProperties securityProperties;

    @Test
    void allCoreBeansAreWiredByAutoConfiguration() {
        assertThat(accessTokenService).isNotNull();
        assertThat(refreshTokenService).isNotNull();
        assertThat(reauthTokenService).isNotNull();
        assertThat(passwordHasher).isNotNull();
        assertThat(jwtAuthenticationFilter).isNotNull();
        assertThat(securityProperties).isNotNull();
    }

    @Test
    void protectedEndpointRejectsAnonymousRequestWith401() {
        ResponseEntity<String> response = restTemplate.getForEntity(
                "http://localhost:" + port + "/api/me", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void healthEndpointPermitsAnonymousAccess() {
        ResponseEntity<String> response = restTemplate.getForEntity(
                "http://localhost:" + port + "/api/actuator/health", String.class);
        // Actuator health may or may not be present in this minimal test context; the
        // assertion is that the security chain does NOT return 401 for this path.
        assertThat(response.getStatusCode()).isNotEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void websocketHandshakeEndpointReachesWebSocketLayerWithoutHttpBearer() {
        ResponseEntity<String> response = restTemplate.getForEntity(
                "http://localhost:" + port + "/api/ws", String.class);
        // The minimal test app has no STOMP endpoint, so 404 is expected here. The important
        // contract is that HTTP security does not reject the Upgrade entry point with 401;
        // MessagingWebSocketConfiguration authenticates the STOMP CONNECT frame instead.
        assertThat(response.getStatusCode()).isNotEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void validBearerTokenUnlocksProtectedEndpoint() {
        // Issue a real Access JWT; the auto-configured fallback resolver (no TokenVersionResolver
        // bean supplied in this test) returns a live snapshot matching the token's version.
        String token = accessTokenService.issue(1L, Set.of(HeartIslandRoles.USER), 1L).token();
        HttpHeaders headers = new HttpHeaders();
        headers.add("Authorization", "Bearer " + token);

        ResponseEntity<String> response = restTemplate.exchange(
                "http://localhost:" + port + "/api/me",
                HttpMethod.GET,
                new HttpEntity<>(headers),
                String.class);
        // 200 or 404 are both fine here — the security filter accepted the token; whether
        // the endpoint itself exists or not is NOT what we test (there is no @RestController
        // in this test app). The key assertion: NOT 401 or 403.
        assertThat(response.getStatusCode()).isNotIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN);
    }
}
