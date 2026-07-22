package cn.heartisland.common.security.token;

import java.time.Instant;
import java.util.Set;

/**
 * Verified payload extracted by {@link AccessTokenService#verify(String, long)}.
 *
 * @param userId       BIGINT business id; serialised as a string in JWT (plan §2.1 — JS safe).
 * @param roles        stable role codes from {@link HeartIslandRoles}; must not be empty.
 * @param tokenVersion persisted token-version claim; mismatches with the live DB row
 *                     surface as {@link AuthErrorCode#TOKEN_REVOKED}.
 * @param expiresAt    taken from the JWT {@code exp} claim; the filter uses it for cache TTL.
 */
public record AccessClaims(long userId, Set<String> roles, long tokenVersion, Instant expiresAt) {

    public AccessClaims {
        if (userId <= 0) {
            throw new IllegalArgumentException("userId must be > 0");
        }
        if (roles == null || roles.isEmpty()) {
            throw new IllegalArgumentException("roles must not be empty");
        }
        if (expiresAt == null) {
            throw new IllegalArgumentException("expiresAt must not be null");
        }
    }
}