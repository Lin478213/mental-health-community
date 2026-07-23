package cn.heartisland.user.repository;

import cn.heartisland.common.security.token.HeartIslandRoles;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.user.model.AccountStatus;
import cn.heartisland.user.model.UserAccount;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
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
