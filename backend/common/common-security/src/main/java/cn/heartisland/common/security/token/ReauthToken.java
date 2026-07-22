package cn.heartisland.common.security.token;

import java.time.Instant;

/**
 * Result of {@link ReauthTokenService#issue(long, String)}.
 *
 * @param token     signed compact JWT; sent via {@code X-Reauth-Token} header.
 * @param userId    user the credential was minted for; never the user id of another account.
 * @param operation operation category (one of {@link ReauthTokenService#ALLOWED_OPERATIONS});
 *                  the credential cannot be replayed for a different operation.
 * @param issuedAt  when the credential was minted.
 * @param expiresAt absolute TTL expiry; default 5 minutes per plan §6.4.
 */
public record ReauthToken(String token, long userId, String operation, Instant issuedAt, Instant expiresAt) {

    public ReauthToken {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("token must not be blank");
        }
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