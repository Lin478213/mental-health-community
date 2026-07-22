package cn.heartisland.common.security.token;

import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.config.CommonSecurityProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;
import java.util.Set;

/**
 * Issues and verifies the short-lived (5-minute default) reauthentication token required
 * for high-risk super-admin operations (plan §5.13, §6.4). The token is bound to
 * <em>both</em> the user id <em>and</em> the operation category, so a credential minted for
 * {@code ADMIN_USER_CREATE} cannot be replayed against {@code ADMIN_USER_DISABLE}.
 *
 * <p>It is explicitly NOT a general Access Token: {@code JwtAuthenticationFilter} does not
 * accept it for ordinary {@code Authorization: Bearer} requests; only the dedicated
 * {@code X-Reauth-Token} plumbing in the admin module reads it, and always together with a
 * valid Access Token and the matching business permission.
 */
public class ReauthTokenService {

    public static final String CLAIM_USER_ID = "ruid";
    public static final String CLAIM_OPERATION = "rop";
    /** Pin issued at as a hex-millis string so admin can shorten the window further if needed. */
    public static final String CLAIM_ISSUED_AT_MILLIS = "riat";

    public static final Set<String> ALLOWED_OPERATIONS = Set.of(
            "ADMIN_USER_CREATE",
            "ADMIN_USER_DISABLE",
            "ADMIN_USER_ENABLE",
            "ADMIN_ROLE_GRANT",
            "ADMIN_ROLE_REVOKE",
            "IDENTITY_UNLOCK_APPROVE"
    );

    private final SecretKey signingKey;
    private final CommonSecurityProperties props;

    public ReauthTokenService(CommonSecurityProperties props) {
        this.props = props;
        this.signingKey = Keys.hmacShaKeyFor(props.getJwtSecret().getBytes(StandardCharsets.UTF_8));
    }

    public ReauthToken issue(long userId, String operation) {
        if (userId <= 0) {
            throw new IllegalArgumentException("userId must be > 0");
        }
        if (operation == null || !ALLOWED_OPERATIONS.contains(operation)) {
            throw new IllegalArgumentException("operation must be one of " + ALLOWED_OPERATIONS);
        }
        Instant now = Instant.now();
        Instant exp = now.plus(props.getReauthTokenTtl());
        String token = Jwts.builder()
                .issuer(props.getIssuer())
                .subject(String.valueOf(userId))
                .claim(CLAIM_USER_ID, userId)
                .claim(CLAIM_OPERATION, operation)
                .claim(CLAIM_ISSUED_AT_MILLIS, now.toEpochMilli())
                .issuedAt(Date.from(now))
                .expiration(Date.from(exp))
                .signWith(signingKey)
                .compact();
        return new ReauthToken(token, userId, operation, now, exp);
    }

    /**
     * Verify signature, expiry, caller-claimed identity and operation match. The caller
     * supplies the authenticated user id so a token minted for user A cannot be presented
     * against user B's request (cross-user use is explicitly forbidden by plan §6.4).
     */
    public ReauthClaims verify(String token, long authenticatedUserId, String expectedOperation) {
        if (token == null || token.isBlank()) {
            throw new InvalidReauthTokenException(AuthErrorCode.REAUTH_TOKEN_INVALID, "blank");
        }
        if (expectedOperation == null || !ALLOWED_OPERATIONS.contains(expectedOperation)) {
            throw new IllegalArgumentException("expectedOperation must be one of " + ALLOWED_OPERATIONS);
        }
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(signingKey)
                    .requireIssuer(props.getIssuer())
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            long tokenUserId = parseLong(claims, CLAIM_USER_ID);
            if (tokenUserId != authenticatedUserId) {
                throw new InvalidReauthTokenException(AuthErrorCode.REAUTH_TOKEN_INVALID, "cross-user");
            }
            String operation = claims.get(CLAIM_OPERATION, String.class);
            if (!expectedOperation.equals(operation)) {
                throw new InvalidReauthTokenException(AuthErrorCode.REAUTH_TOKEN_INVALID, "op-mismatch");
            }
            long issuedAtMillis = parseLong(claims, CLAIM_ISSUED_AT_MILLIS);
            return new ReauthClaims(tokenUserId, operation, Instant.ofEpochMilli(issuedAtMillis),
                    claims.getExpiration().toInstant());
        } catch (InvalidReauthTokenException e) {
            throw e;
        } catch (JwtException | IllegalArgumentException e) {
            throw new InvalidReauthTokenException(AuthErrorCode.REAUTH_TOKEN_INVALID, e.getMessage());
        }
    }

    private static long parseLong(Claims claims, String name) {
        Object raw = claims.get(name);
        if (raw instanceof Number n) return n.longValue();
        if (raw instanceof String s) return Long.parseLong(s);
        if (raw instanceof Integer i) return i.longValue();
        throw new InvalidReauthTokenException(AuthErrorCode.REAUTH_TOKEN_INVALID, "claim " + name);
    }

    /** Pure helper for tests / admin module introspection. */
    public Set<String> allowedOperations() {
        return ALLOWED_OPERATIONS;
    }

    /** Hex format is used only for the numeric "issuedAtMillis" marker so tests can assert it. */
    @SuppressWarnings("unused")
    private static String toHex(long v) {
        return HexFormat.of().toHexDigits(v);
    }
}