package cn.heartisland.common.security.auth;

import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.core.error.ErrorCode;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.security.token.AccessClaims;
import cn.heartisland.common.security.token.AccessTokenService;
import cn.heartisland.common.security.token.InvalidAccessTokenException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * JWT bearer-token filter installed ahead of {@code UsernamePasswordAuthenticationFilter}.
 *
 * <p>Per request:
 * <ol>
 *   <li>If no {@code Authorization: Bearer ...} header is present → no security context is
 *       set; the downstream {@code SecurityFilterChain} authorization rules decide whether
 *       the request is permitted (e.g. {@code /auth/login} is) or rejected with
 *       {@link AuthErrorCode#UNAUTHENTICATED}.</li>
 *   <li>If a bearer token is present → parse + signature-verify via
 *       {@link AccessTokenService#verify(String, long)}, where the expected token version
 *       comes from the user module through {@link TokenVersionResolver}. A version mismatch
 *       or unknown user becomes {@link AuthErrorCode#TOKEN_REVOKED}.</li>
 *   <li>On success the filter registers a {@link PreAuthenticatedAuthenticationToken}
 *       whose principal is {@link AuthenticatedUser} and whose authorities are the live role
 *       codes returned by the resolver (the token's role set is treated as advisory only —
 *       source of truth is the persisted snapshot).</li>
 * </ol>
 *
 * <p>Invalid token paths raise {@link InvalidAccessTokenException}; common-web renders the
 * standard envelope. A business request policy may instead reject an already-authenticated
 * request directly so its stable authorization error reaches the client before dispatch.
 *
 * <p>Reauthentication tokens are explicitly NOT accepted here — only the reauth plumbing
 * in the admin module reads {@code X-Reauth-Token}, and always together with a valid
 * Access Token.
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);

    /** {@code Authorization: Bearer <jwt>}; trim and case-insensitive on the scheme. */
    private static final String BEARER_PREFIX = "Bearer ";

    private final AccessTokenService accessTokenService;
    private final TokenVersionResolver tokenVersionResolver;
    private final AuthenticationFailureHandler failureHandler;
    private final ObjectProvider<AuthenticatedRequestPolicy> requestPolicyProvider;

    public JwtAuthenticationFilter(AccessTokenService accessTokenService,
                                  TokenVersionResolver tokenVersionResolver,
                                  AuthenticationFailureHandler failureHandler) {
        this(accessTokenService, tokenVersionResolver, failureHandler, null);
    }

    public JwtAuthenticationFilter(AccessTokenService accessTokenService,
                                  TokenVersionResolver tokenVersionResolver,
                                  AuthenticationFailureHandler failureHandler,
                                  ObjectProvider<AuthenticatedRequestPolicy> requestPolicyProvider) {
        this.accessTokenService = accessTokenService;
        this.tokenVersionResolver = tokenVersionResolver;
        this.failureHandler = failureHandler;
        this.requestPolicyProvider = requestPolicyProvider;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String token = extractBearer(request);
        if (token == null) {
            filterChain.doFilter(request, response);
            return;
        }
        try {
            authenticate(token, request, response, filterChain);
        } catch (InvalidAccessTokenException ex) {
            log.debug("access token rejected: {}", ex.getMessage());
            SecurityContextHolder.clearContext();
            if (failureHandler != null) {
                failureHandler.onAuthenticationFailure(request, response,
                        new BadCredentialsException(ex.errorCode().code()));
                return;
            }
            throw ex;
        }
    }

    private void authenticate(String token, HttpServletRequest request,
                             HttpServletResponse response, FilterChain filterChain)
            throws IOException, ServletException {
        // Two-step verify: first decode + check signature/expiry to surface AUTH-401-002 with
        // no DB hit when the token is structurally invalid; then look up the user to obtain
        // the live token version and role set. The version mismatch (revocation) is reported
        // against the persisted snapshot, not the token's claim, so that a deleted user row
        // is treated as revoked rather than AUTH-401-002.
        AccessClaims provisional = accessTokenService.verifyWithoutVersion(token);
        TokenVersionResolver.Snapshot snapshot = tokenVersionResolver.lookup(provisional.userId());
        if (snapshot == null || snapshot == TokenVersionResolver.unknown() || !snapshot.enabled()) {
            throw new InvalidAccessTokenException(AuthErrorCode.TOKEN_REVOKED, "snapshot");
        }
        if (provisional.tokenVersion() != snapshot.tokenVersion()) {
            throw new InvalidAccessTokenException(AuthErrorCode.TOKEN_REVOKED, "version");
        }
        AuthenticatedUser principal = new AuthenticatedUser(
                provisional.userId(),
                snapshot.roles(),
                snapshot.tokenVersion(),
                snapshot.mustChangePassword());
        List<SimpleGrantedAuthority> authorities = snapshot.roles().stream()
                .map(SimpleGrantedAuthority::new)
                .collect(Collectors.toList());
        PreAuthenticatedAuthenticationToken authentication = new PreAuthenticatedAuthenticationToken(
                principal, null, authorities);
        authentication.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(authentication);
        AuthenticatedRequestPolicy policy = requestPolicyProvider == null ? null : requestPolicyProvider.getIfAvailable();
        if (policy != null && !policy.permits(principal, request)) {
            renderError(response, HttpServletResponse.SC_FORBIDDEN, policy.denialErrorCode());
            SecurityContextHolder.clearContext();
            return;
        }
        filterChain.doFilter(request, response);
    }

    /** Renders a stable REST error when a security filter must terminate the request. */
    public static void renderError(HttpServletResponse response, int status, ErrorCode error) throws IOException {
        TraceId traceId = TraceId.generate();
        response.setStatus(status);
        response.setCharacterEncoding(java.nio.charset.StandardCharsets.UTF_8.name());
        response.setContentType("application/json");
        response.setHeader("X-Trace-Id", traceId.value());
        response.getWriter().write("{\"code\":\"" + error.code() + "\",\"message\":\"" + error.message()
                + "\",\"data\":null,\"traceId\":\"" + traceId.value() + "\",\"timestamp\":\""
                + java.time.Instant.now() + "\"}");
    }

    private String extractBearer(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (!StringUtils.hasText(header)) return null;
        if (header.length() <= BEARER_PREFIX.length()) return null;
        String prefix = header.substring(0, BEARER_PREFIX.length());
        if (!BEARER_PREFIX.equalsIgnoreCase(prefix)) return null;
        String token = header.substring(BEARER_PREFIX.length()).trim();
        return token.isBlank() ? null : token;
    }

    /** Set by Spring Security on filter registration; used to surface failure inside STOMP CONNECT. */
    public AuthenticationFailureHandler failureHandler() {
        return failureHandler;
    }
}
