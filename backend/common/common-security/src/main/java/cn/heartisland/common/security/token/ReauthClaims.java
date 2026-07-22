package cn.heartisland.common.security.token;

import java.time.Instant;

/**
 * Verified payload extracted by {@link ReauthTokenService#verify(String, long, String)}.
 *
 * @param userId      same as the authenticated user; the filter rejects cross-user use.
 * @param operation   operation category bound to the credential.
 * @param issuedAt    from the {@code riat} claim; admin can shorten the effective window.
 * @param expiresAt   JWT {@code exp} claim; absolute expiry (default 5 minutes).
 */
public record ReauthClaims(long userId, String operation, Instant issuedAt, Instant expiresAt) {

    public ReauthClaims {
        if (userId <= 0) {
            throw new IllegalArgumentException("userId must be > 0");
        }
        if (operation == null || operation.isBlank()) {
            throw new IllegalArgumentException("operation must not be blank");
        }
        if (issuedAt == null || expiresAt == null) {
            throw new IllegalArgumentException("issuedAt/expiresAt must not be null");
        }
    }
}