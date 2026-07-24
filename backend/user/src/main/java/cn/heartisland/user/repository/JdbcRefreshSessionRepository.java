package cn.heartisland.user.repository;

import cn.heartisland.user.entity.RefreshSession;

import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public class JdbcRefreshSessionRepository implements RefreshSessionRepository {
    private final JdbcTemplate jdbc;

    public JdbcRefreshSessionRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public void insert(RefreshSession session) {
        jdbc.update("""
                INSERT INTO refresh_session (id, user_id, token_hash, family_id, device_id, expires_at, revoked_at,
                    replaced_by_id, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, session.id(), session.userId(), session.tokenHash(), session.familyId(), session.deviceId(),
                session.expiresAt(), session.revokedAt(), session.replacedById(), Instant.now());
    }

    @Override
    public Optional<RefreshSession> findByTokenHashForUpdate(String tokenHash) {
        List<RefreshSession> rows = jdbc.query("""
                SELECT id, user_id, token_hash, family_id, device_id, expires_at, revoked_at, replaced_by_id
                  FROM refresh_session WHERE token_hash = ? FOR UPDATE
                """, (rs, rowNum) -> map(rs), tokenHash);
        return rows.stream().findFirst();
    }

    @Override
    public void revokeAndReplace(long sessionId, long replacementId, Instant revokedAt) {
        if (jdbc.update("UPDATE refresh_session SET revoked_at = ?, replaced_by_id = ? WHERE id = ? AND revoked_at IS NULL AND replaced_by_id IS NULL",
                revokedAt, replacementId, sessionId) != 1) {
            throw new IllegalStateException("refresh session no longer active");
        }
    }

    @Override
    public void revokeFamily(String familyId, Instant revokedAt) {
        jdbc.update("UPDATE refresh_session SET revoked_at = COALESCE(revoked_at, ?) WHERE family_id = ?", revokedAt, familyId);
    }

    @Override
    public void revokeUser(long userId, Instant revokedAt) {
        jdbc.update("UPDATE refresh_session SET revoked_at = COALESCE(revoked_at, ?) WHERE user_id = ?", revokedAt, userId);
    }

    private static RefreshSession map(ResultSet rs) throws java.sql.SQLException {
        var replacedById = rs.getObject("replaced_by_id", Long.class);
        var revokedAt = rs.getTimestamp("revoked_at");
        return new RefreshSession(rs.getLong("id"), rs.getLong("user_id"), rs.getString("token_hash"),
                rs.getString("family_id"), rs.getString("device_id"), rs.getTimestamp("expires_at").toInstant(),
                revokedAt == null ? null : revokedAt.toInstant(), replacedById);
    }
}
