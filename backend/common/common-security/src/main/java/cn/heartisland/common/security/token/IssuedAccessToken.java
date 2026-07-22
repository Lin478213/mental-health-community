package cn.heartisland.common.security.token;

import java.time.Duration;
import java.time.Instant;

/**
 * Result of {@link AccessTokenService#issue(long, java.util.Set, long)}.
 *
 * @param token     signed compact JWT; sent by clients in {@code Authorization: Bearer}.
 * @param expiresAt when the token stops being accepted; clients should refresh before then.
 * @param expiresIn convenience TTL for the {@code expiresIn} response field (plan §3.1).
 */
public record IssuedAccessToken(String token, Instant expiresAt, Duration expiresIn) {

    public IssuedAccessToken {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("token must not be blank");
        }
        if (expiresAt == null) {
            throw new IllegalArgumentException("expiresAt must not be null");
        }
        if (expiresIn == null || expiresIn.isZero() || expiresIn.isNegative()) {
            throw new IllegalArgumentException("expiresIn must be positive");
        }
    }
}