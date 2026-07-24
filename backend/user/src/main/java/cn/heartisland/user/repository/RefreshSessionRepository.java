package cn.heartisland.user.repository;

import cn.heartisland.user.entity.RefreshSession;

import java.time.Instant;
import java.util.Optional;

public interface RefreshSessionRepository {
    void insert(RefreshSession session);
    Optional<RefreshSession> findByTokenHashForUpdate(String tokenHash);
    void revokeAndReplace(long sessionId, long replacementId, Instant revokedAt);
    void revokeFamily(String familyId, Instant revokedAt);
    void revokeUser(long userId, Instant revokedAt);
}
