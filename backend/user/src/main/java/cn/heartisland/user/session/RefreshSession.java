package cn.heartisland.user.session;

import java.time.Instant;

public record RefreshSession(long id, long userId, String tokenHash, String familyId, String deviceId,
                             Instant expiresAt, Instant revokedAt, Long replacedById) {
    public boolean expiredAt(Instant now) { return !expiresAt.isAfter(now); }
    public boolean activeAt(Instant now) { return revokedAt == null && replacedById == null && !expiredAt(now); }
}
