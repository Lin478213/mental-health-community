package cn.heartisland.common.security.token;

import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.config.CommonSecurityProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Set;

/**
 * Issues and verifies short-lived Access JWTs (plan §6.4). Tokens carry the user id (as a
 * string — IDs are BIGINT and JS cannot represent 64-bit integers losslessly), the user's
 * current role set, a {@code tokenVersion} claim (so a session-wide revocation can be
 * performed by bumping the persisted version), and the deterministic issuer.
 *
 * <p>The token never carries the password, refresh-token family, or any PII beyond the user
 * id and role names; audited fields stay on the server side.
 *
 * <p>Parsing failures are translated to {@link AuthErrorCode#TOKEN_INVALID} via
 * {@link InvalidAccessTokenException} so the REST filter and the STOMP {@code CONNECT}
 * interceptor can render a single stable error code (plan §5.14 — no duplicate
 * {@code AUTH-401-*} codes are minted).
 */
public class AccessTokenService {

    private static final Logger log = LoggerFactory.getLogger(AccessTokenService.class);

    public static final String CLAIM_USER_ID = "uid";
    public static final String CLAIM_ROLES = "roles";
    public static final String CLAIM_TOKEN_VERSION = "tv";

    private final SecretKey signingKey;
    private final CommonSecurityProperties props;

    public AccessTokenService(CommonSecurityProperties props) {
        this.props = props;
        byte[] keyBytes = props.getJwtSecret().getBytes(StandardCharsets.UTF_8);
        // Keys.hmacShaKeyFor pads/truncates to the minimum HMAC-SHA256 length; an explicitly
        // short key surfaces a.IllegalArgumentException early so we can reject in tests.
        this.signingKey = Keys.hmacShaKeyFor(keyBytes);
    }

    /** Issue a new Access JWT for {@code userId}/{@code roles} at {@code tokenVersion}. */
    public IssuedAccessToken issue(long userId, Set<String> roles, long tokenVersion) {
        if (roles == null || roles.isEmpty()) {
            throw new IllegalArgumentException("roles must not be empty");
        }
        Instant now = Instant.now();
        Instant exp = now.plus(props.getAccessTokenTtl());
        String token = Jwts.builder()
                .issuer(props.getIssuer())
                .subject(String.valueOf(userId))
                .claim(CLAIM_USER_ID, userId)
                .claim(CLAIM_ROLES, roles)
                .claim(CLAIM_TOKEN_VERSION, tokenVersion)
                .issuedAt(Date.from(now))
                .expiration(Date.from(exp))
                .signWith(signingKey)
                .compact();
        return new IssuedAccessToken(token, exp, props.getAccessTokenTtl());
    }

    /**
     * Verify signature, expiry, shape and the persisted {@code tokenVersion} (caller supplies
     * the live version; a mismatch means the session was revoked).
     */
    public AccessClaims verify(String token, long expectedTokenVersion) {
        AccessClaims claims = verifyWithoutVersion(token);
        if (claims.tokenVersion() != expectedTokenVersion) {
            log.debug("access token version mismatch: token={} persisted={}",
                    claims.tokenVersion(), expectedTokenVersion);
            throw new InvalidAccessTokenException(AuthErrorCode.TOKEN_REVOKED, "version");
        }
        return claims;
    }

    /**
     * Verify signature, expiry and shape, returning the {@code tokenVersion} carried by the
     * token WITHOUT comparing it against the persisted value. Used by
     * {@link cn.heartisland.common.security.auth.JwtAuthenticationFilter} so it can defer the
     * version check to after the {@link cn.heartisland.common.security.auth.TokenVersionResolver}
     * lookup — that lookup is what produces the live tokenVersion to compare against, and is
     * also what surfaces {@link AuthErrorCode#TOKEN_REVOKED} when the user row is gone (a
     * deleted/banned user has no persisted version, so the token cannot be accepted even if
     * its signature/expiry are still valid).
     */
    public AccessClaims verifyWithoutVersion(String token) {
        if (token == null || token.isBlank()) {
            throw new InvalidAccessTokenException(AuthErrorCode.TOKEN_INVALID, "blank");
        }
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(signingKey)
                    .requireIssuer(props.getIssuer())
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            long userId = parseUserId(claims);
            long tokenVersion = parseTokenVersion(claims);
            Set<String> roles = parseRoles(claims);
            return new AccessClaims(userId, roles, tokenVersion, claims.getExpiration().toInstant());
        } catch (InvalidAccessTokenException e) {
            throw e;
        } catch (JwtException | IllegalArgumentException e) {
            log.debug("access token verification failed: {}", e.getMessage());
            throw new InvalidAccessTokenException(AuthErrorCode.TOKEN_INVALID, e.getMessage());
        }
    }

    public Duration accessTokenTtl() {
        return props.getAccessTokenTtl();
    }

    private static long parseUserId(Claims claims) {
        Object raw = claims.get(CLAIM_USER_ID);
        if (raw instanceof Number n) return n.longValue();
        if (raw instanceof String s) return Long.parseLong(s);
        throw new InvalidAccessTokenException(AuthErrorCode.TOKEN_INVALID, "uid");
    }

    private static long parseTokenVersion(Claims claims) {
        Object raw = claims.get(CLAIM_TOKEN_VERSION);
        if (raw instanceof Number n) return n.longValue();
        if (raw instanceof String s) return Long.parseLong(s);
        throw new InvalidAccessTokenException(AuthErrorCode.TOKEN_INVALID, "tv");
    }

    @SuppressWarnings("unchecked")
    private static Set<String> parseRoles(Claims claims) {
        Object raw = claims.get(CLAIM_ROLES);
        if (raw instanceof Set<?> s) return (Set<String>) s;
        if (raw instanceof java.util.List<?> l) return Set.copyOf((java.util.List<String>) l);
        throw new InvalidAccessTokenException(AuthErrorCode.TOKEN_INVALID, "roles");
    }
}