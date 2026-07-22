package cn.heartisland.common.security.token;

import java.time.Instant;

/**
 * Opaque refresh token issued by the user module. Unlike access JWTs, refresh tokens are
 * single-use random strings (UUID-style) — the user module stores only their SHA-256
 * hash, family id, device session and expiry (plan §6.4). common-security exposes the
 * value object and an extractor; persistence lives in user so the hashing and rotation
 * logic stay co-located with the session lifecycle.
 *
 * @param token       raw opaque value sent to the client once; never persisted in clear.
 * @param familyId    sequence shared across rotations of the same session; reuse of an
 *                    already-rotated member of the family revokes the whole family.
 * @param deviceId    device session identifier (e.g. UA hash) so refresh can be scoped.
 * @param expiresAt   absolute expiry; the user module purges rows beyond this time.
 */
public record IssuedRefreshToken(String token, String familyId, String deviceId, Instant expiresAt) {

    public IssuedRefreshToken {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("token must not be blank");
        }
        if (familyId == null || familyId.isBlank()) {
            throw new IllegalArgumentException("familyId must not be blank");
        }
        if (deviceId == null || deviceId.isBlank()) {
            throw new IllegalArgumentException("deviceId must not be blank");
        }
        if (expiresAt == null) {
            throw new IllegalArgumentException("expiresAt must not be null");
        }
    }
}