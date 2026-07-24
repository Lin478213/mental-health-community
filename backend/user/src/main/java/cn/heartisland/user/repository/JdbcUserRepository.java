package cn.heartisland.user.repository;

import cn.heartisland.common.security.token.HeartIslandRoles;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.user.entity.AccountStatus;
import cn.heartisland.user.entity.UserAccount;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.LongSupplier;

public class JdbcUserRepository implements UserRepository {
    private static final String ACCOUNT_SELECT = """
            SELECT id, email, password_hash, nickname, avatar_file_id, bio, status,
                   token_version, must_change_password, last_login_at
              FROM app_user
             WHERE id = ? AND deleted = 0
            """;
    private final JdbcTemplate jdbc;
    private final TraceContextView traceContext;
    private final LongSupplier idGenerator;

    public JdbcUserRepository(JdbcTemplate jdbc, TraceContextView traceContext, LongSupplier idGenerator) {
        this.jdbc = jdbc;
        this.traceContext = traceContext;
        this.idGenerator = idGenerator;
    }

    @Override
    public Optional<UserAccount> findById(long userId) {
        List<UserAccount> accounts = jdbc.query(ACCOUNT_SELECT, (rs, rowNum) -> mapAccount(rs), userId);
        return accounts.stream().findFirst();
    }

    @Override
    public Optional<UserAccount> findByEmail(String normalizedEmail) {
        List<UserAccount> accounts = jdbc.query(ACCOUNT_SELECT.replace("id = ?", "email = ?"),
                (rs, rowNum) -> mapAccount(rs), normalizedEmail);
        return accounts.stream().findFirst();
    }

    @Override
    public void insert(UserAccount account) {
        try {
            Instant now = Instant.now();
            String traceId = traceContext.currentTraceId().orElseGet(TraceId::generate).value();
            jdbc.update("""
                    INSERT INTO app_user (id, email, password_hash, nickname, avatar_file_id, bio, status,
                        token_version, must_change_password, last_login_at, created_at, updated_at,
                        created_trace_id, updated_trace_id, deleted, version)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, 0)
                    """, account.id(), account.email(), account.passwordHash(), account.nickname(),
                    account.avatarFileId(), account.bio(), account.status().name(), account.tokenVersion(),
                    account.mustChangePassword(), account.lastLoginAt(), now, now,
                    traceId, traceId);
            jdbc.update("""
                    INSERT INTO user_role (id, user_id, role_id, granted_at, created_at)
                    SELECT ?, ?, id, ?, ? FROM role WHERE code = ?
                    """, idGenerator.getAsLong(), account.id(), now, now, HeartIslandRoles.USER);
        } catch (DataIntegrityViolationException ex) {
            throw ex;
        }
    }

    @Override
    public void updateProfile(long userId, String nickname, Long avatarFileId, String bio) {
        String traceId = traceContext.currentTraceId().orElseGet(TraceId::generate).value();
        if (jdbc.update("""
                UPDATE app_user SET nickname = ?, avatar_file_id = ?, bio = ?, updated_at = ?,
                    updated_trace_id = ?, version = version + 1
                 WHERE id = ? AND deleted = 0
                """, nickname, avatarFileId, bio, Instant.now(), traceId, userId) != 1) {
            throw new IllegalStateException("account not found while updating profile");
        }
    }

    @Override
    public void updatePassword(long userId, String passwordHash) {
        String traceId = traceContext.currentTraceId().orElseGet(TraceId::generate).value();
        if (jdbc.update("""
                UPDATE app_user SET password_hash = ?, must_change_password = 0, token_version = token_version + 1,
                    updated_at = ?, updated_trace_id = ?, version = version + 1
                 WHERE id = ? AND deleted = 0
                """, passwordHash, Instant.now(), traceId, userId) != 1) {
            throw new IllegalStateException("account not found while changing password");
        }
        jdbc.update("""
                UPDATE temporary_password_reset SET used_at = COALESCE(used_at, ?)
                 WHERE user_id = ? AND used_at IS NULL
                """, Instant.now(), userId);
    }

    @Override
    public void resetPassword(long userId, String passwordHash, long resetId, long resetBy, String reason, Instant expiresAt) {
        Instant now = Instant.now();
        String traceId = traceContext.currentTraceId().orElseGet(TraceId::generate).value();
        if (jdbc.update("""
                UPDATE app_user SET password_hash = ?, must_change_password = 1, token_version = token_version + 1,
                    updated_at = ?, updated_trace_id = ?, version = version + 1
                 WHERE id = ? AND deleted = 0
                """, passwordHash, now, traceId, userId) != 1) {
            throw new IllegalStateException("account not found while resetting password");
        }
        jdbc.update("UPDATE temporary_password_reset SET used_at = COALESCE(used_at, ?) WHERE user_id = ? AND used_at IS NULL",
                now, userId);
        recordTemporaryPasswordReset(userId, currentTokenVersion(userId), resetBy, reason, expiresAt, resetId);
    }

    @Override
    public void recordTemporaryPasswordReset(long userId, long passwordVersion, Long resetBy, String reason,
                                              Instant expiresAt, long resetId) {
        jdbc.update("""
                INSERT INTO temporary_password_reset (id, user_id, password_version, reset_by, reason, used_at, expires_at, created_at)
                VALUES (?, ?, ?, ?, ?, NULL, ?, ?)
                """, resetId, userId, passwordVersion, resetBy, reason, expiresAt, Instant.now());
    }

    @Override
    public boolean temporaryPasswordActive(long userId, long passwordVersion) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM temporary_password_reset
                 WHERE user_id = ? AND password_version = ? AND used_at IS NULL AND expires_at > UTC_TIMESTAMP(6)
                """, Integer.class, userId, passwordVersion);
        return count != null && count == 1;
    }

    private long currentTokenVersion(long userId) {
        Long version = jdbc.queryForObject("SELECT token_version FROM app_user WHERE id = ? AND deleted = 0",
                Long.class, userId);
        if (version == null) throw new IllegalStateException("account not found while recording reset");
        return version;
    }

    @Override
    public OptionalLong findSuperAdminIdForUpdate() {
        jdbc.queryForObject("SELECT id FROM role WHERE code = ? FOR UPDATE", Long.class, HeartIslandRoles.SUPER_ADMIN);
        List<Long> ids = jdbc.queryForList("""
                SELECT ur.user_id FROM user_role ur JOIN role r ON r.id = ur.role_id
                 WHERE r.code = ? AND ur.revoked_at IS NULL
                 LIMIT 1 FOR UPDATE
                """, Long.class, HeartIslandRoles.SUPER_ADMIN);
        return ids.isEmpty() ? OptionalLong.empty() : OptionalLong.of(ids.getFirst());
    }

    @Override
    public void grantRole(long userId, String roleCode, Long grantedBy) {
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO user_role (id, user_id, role_id, granted_by, granted_at, created_at)
                SELECT ?, ?, id, ?, ?, ? FROM role WHERE code = ?
                """, idGenerator.getAsLong(), userId, grantedBy, now, now, roleCode);
    }

    @Override
    public void grantRoleIfAbsent(long userId, String roleCode, Long grantedBy) {
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO user_role (id, user_id, role_id, granted_by, granted_at, created_at)
                SELECT ?, ?, r.id, ?, ?, ? FROM role r
                 WHERE r.code = ? AND NOT EXISTS (
                    SELECT 1 FROM user_role active WHERE active.user_id = ? AND active.role_id = r.id
                      AND active.revoked_at IS NULL
                 )
                """, idGenerator.getAsLong(), userId, grantedBy, now, now, roleCode, userId);
    }

    private UserAccount mapAccount(ResultSet rs) throws java.sql.SQLException {
        long userId = rs.getLong("id");
        return new UserAccount(userId, rs.getString("email"), rs.getString("password_hash"),
                rs.getString("nickname"), rs.getObject("avatar_file_id", Long.class), rs.getString("bio"),
                AccountStatus.valueOf(rs.getString("status")), rs.getLong("token_version"),
                rs.getBoolean("must_change_password"), toInstant(rs, "last_login_at"), rolesFor(userId));
    }

    private LinkedHashSet<String> rolesFor(long userId) {
        return new LinkedHashSet<>(jdbc.queryForList("""
                SELECT r.code FROM user_role ur JOIN role r ON r.id = ur.role_id
                 WHERE ur.user_id = ? AND ur.revoked_at IS NULL
                """, String.class, userId));
    }

    private static Instant toInstant(ResultSet rs, String column) throws java.sql.SQLException {
        var value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
