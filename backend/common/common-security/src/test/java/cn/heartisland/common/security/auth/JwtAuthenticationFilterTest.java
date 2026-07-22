package cn.heartisland.common.security.auth;

import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.config.CommonSecurityProperties;
import cn.heartisland.common.security.token.AccessTokenService;
import cn.heartisland.common.security.token.HeartIslandRoles;
import cn.heartisland.common.security.token.InvalidAccessTokenException;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Duration;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure filter unit tests using Mockito for both collaborators. The {@link AccessTokenService}
 * is wired with a real instance (its own behaviour is covered by {@code AccessTokenServiceTest})
 * so the integration between the filter and the service stays realistic.
 */
class JwtAuthenticationFilterTest {

    private static final long USER_ID = 42L;
    private static final long TOKEN_VERSION = 9L;
    private static final String SECRET = "jwt-test-secret-key-of-32-bytes-xxxxxxxx";

    private AccessTokenService tokenService;
    private TokenVersionResolver resolver;
    private JwtAuthenticationFilter filter;

    @BeforeEach
    void setUp() {
        CommonSecurityProperties props = new CommonSecurityProperties();
        props.setJwtSecret(SECRET);
        props.setAccessTokenTtl(Duration.ofMinutes(15));
        props.setIssuer("heart-island-test");
        tokenService = new AccessTokenService(props);
        resolver = mock(TokenVersionResolver.class);
        SecurityContextHolder.clearContext();
        filter = new JwtAuthenticationFilter(tokenService, resolver, null);
    }

    @Test
    void requestWithoutBearerProceedsAnonymously() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain, times(1)).doFilter(request, response);
        verify(resolver, never()).lookup(anyLong());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void requestWithBlankBearerProceedsAnonymously() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/x");
        request.addHeader("Authorization", "Bearer    ");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain, times(1)).doFilter(request, response);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void requestWithValidBearerEstablishesAuthenticationPrincipal() throws Exception {
        String token = tokenService.issue(USER_ID, Set.of(HeartIslandRoles.USER), TOKEN_VERSION).token();
        when(resolver.lookup(USER_ID))
                .thenReturn(new TokenVersionResolver.Snapshot(TOKEN_VERSION, Set.of(HeartIslandRoles.USER), true));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/x");
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain, times(1)).doFilter(request, response);
        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isInstanceOf(AuthenticatedUser.class);
        AuthenticatedUser principal = (AuthenticatedUser) auth.getPrincipal();
        assertThat(principal.userId()).isEqualTo(USER_ID);
        assertThat(principal.roles()).containsExactly(HeartIslandRoles.USER);
        assertThat(principal.tokenVersion()).isEqualTo(TOKEN_VERSION);
    }

    @Test
    void revokedTokenRejectedByVersionMismatch() {
        String token = tokenService.issue(USER_ID, Set.of(HeartIslandRoles.USER), TOKEN_VERSION).token();
        // Persisted version is bumped to 10 → the presented 9 must be rejected as revoked.
        when(resolver.lookup(USER_ID))
                .thenReturn(new TokenVersionResolver.Snapshot(10L, Set.of(HeartIslandRoles.USER), true));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/x");
        request.addHeader("Authorization", "Bearer " + token);

        assertThatThrownBy(() -> filter.doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class)))
                .isInstanceOf(InvalidAccessTokenException.class)
                .extracting("errorCode")
                .isEqualTo(AuthErrorCode.TOKEN_REVOKED);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void disabledAccountRejectedAsRevoked() {
        String token = tokenService.issue(USER_ID, Set.of(HeartIslandRoles.ADMIN), TOKEN_VERSION).token();
        when(resolver.lookup(USER_ID))
                .thenReturn(new TokenVersionResolver.Snapshot(TOKEN_VERSION, Set.of(HeartIslandRoles.ADMIN), false));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/x");
        request.addHeader("Authorization", "Bearer " + token);

        assertThatThrownBy(() -> filter.doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class)))
                .isInstanceOf(InvalidAccessTokenException.class)
                .extracting("errorCode")
                .isEqualTo(AuthErrorCode.TOKEN_REVOKED);
    }

    @Test
    void unknownUserRejectedAsRevoked() {
        String token = tokenService.issue(USER_ID, Set.of(HeartIslandRoles.USER), TOKEN_VERSION).token();
        when(resolver.lookup(USER_ID)).thenReturn(TokenVersionResolver.unknown());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/x");
        request.addHeader("Authorization", "Bearer " + token);

        assertThatThrownBy(() -> filter.doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class)))
                .isInstanceOf(InvalidAccessTokenException.class)
                .extracting("errorCode")
                .isEqualTo(AuthErrorCode.TOKEN_REVOKED);
    }

    @Test
    void tamperedTokenRejectedAsInvalidBeforeResolver() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/x");
        request.addHeader("Authorization", "Bearer not.a.real.jwt");

        assertThatThrownBy(() -> filter.doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class)))
                .isInstanceOf(InvalidAccessTokenException.class)
                .extracting("errorCode")
                .isEqualTo(AuthErrorCode.TOKEN_INVALID);
        verify(resolver, never()).lookup(anyLong());
    }

    @Test
    void resolverRolesOverrideTokenRolesInSecurityContext() throws Exception {
        // Token issued with USER role; persisted snapshot returns USER+ADMIN. The persistent
        // snapshot is the source of truth (plan #6.4: "the JWT claim is treated as advisory").
        String token = tokenService.issue(USER_ID, Set.of(HeartIslandRoles.USER), TOKEN_VERSION).token();
        when(resolver.lookup(USER_ID)).thenReturn(new TokenVersionResolver.Snapshot(
                TOKEN_VERSION, Set.of(HeartIslandRoles.USER, HeartIslandRoles.ADMIN), true));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/x");
        request.addHeader("Authorization", "Bearer " + token);
        FilterChain chain = mock(FilterChain.class);

        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);

        verify(chain, times(1)).doFilter(request, response);
        AuthenticatedUser principal = (AuthenticatedUser) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        assertThat(principal.roles()).containsExactlyInAnyOrder(HeartIslandRoles.USER, HeartIslandRoles.ADMIN);
    }
}