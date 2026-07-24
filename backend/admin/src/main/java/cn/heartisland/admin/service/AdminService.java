package cn.heartisland.admin.service;

import cn.heartisland.admin.AdminErrorCode;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.log.audit.AuditEvent;
import cn.heartisland.common.log.audit.AuditResult;
import cn.heartisland.common.log.audit.TransactionalAuditService;
import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.common.security.password.PasswordHasher;
import cn.heartisland.common.security.token.ReauthToken;
import cn.heartisland.common.security.token.ReauthTokenService;
import cn.heartisland.common.web.error.BusinessException;
import cn.heartisland.user.entity.AccountStatus;
import cn.heartisland.user.entity.UserAccount;
import cn.heartisland.user.repository.UserRepository;
import cn.heartisland.user.service.TemporaryPasswordResult;
import cn.heartisland.user.service.RefreshSessionService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.LongSupplier;

public class AdminService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] PASSWORD_ALPHABET =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%^&*".toCharArray();
    private static final Set<String> ROLE_CODES = Set.of("ADMIN", "VOLUNTEER", "COUNSELOR");

    private final JdbcTemplate jdbc;
    private final LongSupplier ids;
    private final UserRepository users;
    private final PasswordHasher passwords;
    private final RefreshSessionService sessions;
    private final ReauthTokenService reauth;
    private final TransactionalAuditService audit;
    private final TraceContextView traceContext;

    public AdminService(JdbcTemplate jdbc, LongSupplier ids, UserRepository users, PasswordHasher passwords,
                        RefreshSessionService sessions, ReauthTokenService reauth,
                        TransactionalAuditService audit, TraceContextView traceContext) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.users = users;
        this.passwords = passwords;
        this.sessions = sessions;
        this.reauth = reauth;
        this.audit = audit;
        this.traceContext = traceContext;
    }

    public DashboardView dashboard(AuthenticatedUser actor) {
        requireAdmin(actor);
        return new DashboardView(count("moderation_case", "status IN ('PENDING','IN_REVIEW','ESCALATED')"),
                count("report", "status IN ('PENDING','PROCESSING')"),
                count("crisis_event", "status IN ('OPEN','ASSESSING','ESCALATED')"),
                count("volunteer_application", "status IN ('PENDING','NEEDS_INFO')"),
                count("counselor_application", "status IN ('PENDING','NEEDS_INFO')"),
                count("appointment", "status = 'PENDING'"));
    }

    public List<UserView> users(AuthenticatedUser actor, String status, String role, int page, int size) {
        requireAdmin(actor);
        String normalizedStatus = optionalEnum(status, Set.of("ACTIVE", "BANNED", "DISABLED"));
        String normalizedRole = optionalEnum(role, Set.of("USER", "VOLUNTEER", "COUNSELOR", "ADMIN", "SUPER_ADMIN"));
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder("""
                SELECT u.id, u.email, u.nickname, u.status, u.must_change_password, u.created_at,
                       GROUP_CONCAT(DISTINCT r.code ORDER BY r.code SEPARATOR ',') AS role_codes
                  FROM app_user u
                  LEFT JOIN user_role ur ON ur.user_id = u.id AND ur.revoked_at IS NULL
                  LEFT JOIN role r ON r.id = ur.role_id
                 WHERE u.deleted = 0
                """);
        if (normalizedStatus != null) { sql.append(" AND u.status = ?"); args.add(normalizedStatus); }
        if (normalizedRole != null) {
            sql.append(" AND EXISTS (SELECT 1 FROM user_role filter_ur JOIN role filter_r ON filter_r.id = filter_ur.role_id WHERE filter_ur.user_id = u.id AND filter_ur.revoked_at IS NULL AND filter_r.code = ?)");
            args.add(normalizedRole);
        }
        sql.append(" GROUP BY u.id, u.email, u.nickname, u.status, u.must_change_password, u.created_at ORDER BY u.created_at DESC, u.id DESC LIMIT ? OFFSET ?");
        args.add(Math.max(1, Math.min(size, 100)));
        args.add((long) (Math.max(1, page) - 1) * Math.max(1, Math.min(size, 100)));
        return jdbc.query(sql.toString(), (rs, row) -> new UserView(Long.toString(rs.getLong("id")), rs.getString("email"),
                rs.getString("nickname"), rs.getString("status"), splitRoles(rs.getString("role_codes")),
                rs.getBoolean("must_change_password"), rs.getTimestamp("created_at").toInstant()), args.toArray());
    }

    public ReauthView reauthenticate(AuthenticatedUser actor, String password, String operation) {
        requireAdmin(actor);
        String op = normalizeOperation(operation);
        UserAccount account = users.findById(actor.userId()).orElseThrow(() -> new BusinessException(AuthErrorCode.TOKEN_REVOKED, "account"));
        if (!passwords.matches(password, account.passwordHash())) {
            denied(actor, "ADMIN_REAUTH_FAILED", "ADMIN", actor.userId(), AuthErrorCode.REAUTH_TOKEN_INVALID.code());
            throw new BusinessException(AuthErrorCode.REAUTH_TOKEN_INVALID, "password");
        }
        ReauthToken issued = reauth.issue(actor.userId(), op);
        audit(actor, "ADMIN_REAUTHENTICATED", "ADMIN", actor.userId(), AuditResult.SUCCESS, null);
        return new ReauthView(issued.token(), issued.expiresAt(), op);
    }

    @Transactional
    public TemporaryPasswordResult createAdmin(AuthenticatedUser actor, String reauthToken, String email,
                                               String nickname, String reason) {
        verifyHighRisk(actor, reauthToken, "ADMIN_USER_CREATE", reason);
        String normalizedEmail = normalizeEmail(email);
        String normalizedNickname = required(nickname, 50);
        String normalizedReason = required(reason, 500);
        String temporary = generatePassword();
        long userId = ids.getAsLong();
        Instant expiresAt = Instant.now().plusSeconds(24 * 3600);
        try {
            users.insert(new UserAccount(userId, normalizedEmail, passwords.hash(temporary), normalizedNickname, null, null,
                    AccountStatus.ACTIVE, 1L, true, null, Set.of("USER")));
        } catch (DataIntegrityViolationException ex) {
            throw new BusinessException(AdminErrorCode.CONFLICT, "email already exists");
        }
        users.grantRoleIfAbsent(userId, "ADMIN", actor.userId());
        users.recordTemporaryPasswordReset(userId, 1L, actor.userId(), normalizedReason, expiresAt, ids.getAsLong());
        audit(actor, "ADMIN_USER_CREATED", "USER", userId, AuditResult.SUCCESS, null);
        return new TemporaryPasswordResult(temporary, expiresAt);
    }

    @Transactional
    public void grantRole(AuthenticatedUser actor, String token, long targetUserId, String role, String reason) {
        verifyHighRisk(actor, token, "ADMIN_ROLE_GRANT", reason);
        String code = validRole(role);
        guardTarget(actor, targetUserId);
        if (users.findById(targetUserId).isEmpty()) throw new BusinessException(AdminErrorCode.NOT_FOUND, "user");
        users.grantRoleIfAbsent(targetUserId, code, actor.userId());
        audit(actor, "ADMIN_ROLE_GRANTED", "USER_ROLE", targetUserId, AuditResult.SUCCESS, null);
    }

    @Transactional
    public void revokeRole(AuthenticatedUser actor, String token, long targetUserId, String role, String reason) {
        verifyHighRisk(actor, token, "ADMIN_ROLE_REVOKE", reason);
        String code = validRole(role);
        guardTarget(actor, targetUserId);
        int changed = jdbc.update("""
                UPDATE user_role ur JOIN role r ON r.id = ur.role_id
                   SET ur.revoked_by = ?, ur.revoked_at = ?
                 WHERE ur.user_id = ? AND r.code = ? AND ur.revoked_at IS NULL
                """, actor.userId(), Instant.now(), targetUserId, code);
        if (changed != 1) throw new BusinessException(AdminErrorCode.CONFLICT, "role not active");
        audit(actor, "ADMIN_ROLE_REVOKED", "USER_ROLE", targetUserId, AuditResult.SUCCESS, null);
    }

    @Transactional
    public void disable(AuthenticatedUser actor, String token, long targetUserId, String reason) {
        verifyHighRisk(actor, token, "ADMIN_USER_DISABLE", reason);
        guardTarget(actor, targetUserId);
        int changed = jdbc.update("UPDATE app_user SET status = 'DISABLED', token_version = token_version + 1, updated_at = UTC_TIMESTAMP(6), updated_by = ? WHERE id = ? AND deleted = 0 AND status = 'ACTIVE' AND EXISTS (SELECT 1 FROM user_role ur JOIN role r ON r.id = ur.role_id WHERE ur.user_id = app_user.id AND ur.revoked_at IS NULL AND r.code = 'ADMIN')", actor.userId(), targetUserId);
        if (changed != 1) throw new BusinessException(AdminErrorCode.CONFLICT, "admin status");
        sessions.revokeAll(targetUserId);
        audit(actor, "ADMIN_USER_DISABLED", "USER", targetUserId, AuditResult.SUCCESS, null);
    }

    @Transactional
    public void enable(AuthenticatedUser actor, String token, long targetUserId, String reason) {
        verifyHighRisk(actor, token, "ADMIN_USER_ENABLE", reason);
        guardTarget(actor, targetUserId);
        int changed = jdbc.update("UPDATE app_user SET status = 'ACTIVE', updated_at = UTC_TIMESTAMP(6), updated_by = ? WHERE id = ? AND deleted = 0 AND status = 'DISABLED' AND EXISTS (SELECT 1 FROM user_role ur JOIN role r ON r.id = ur.role_id WHERE ur.user_id = app_user.id AND ur.revoked_at IS NULL AND r.code = 'ADMIN')", actor.userId(), targetUserId);
        if (changed != 1) throw new BusinessException(AdminErrorCode.CONFLICT, "admin status");
        audit(actor, "ADMIN_USER_ENABLED", "USER", targetUserId, AuditResult.SUCCESS, null);
    }

    public List<VolunteerApplicationView> volunteerApplications(AuthenticatedUser actor, String status, int page, int size) {
        requireAdmin(actor);
        return jdbc.query("SELECT id, applicant_id, status, reviewer_id, review_note, created_at, updated_at FROM volunteer_application WHERE (? IS NULL OR status = ?) ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
                (rs, row) -> new VolunteerApplicationView(Long.toString(rs.getLong("id")), Long.toString(rs.getLong("applicant_id")), rs.getString("status"), rs.getObject("reviewer_id", Long.class), rs.getString("review_note"), rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant()),
                optionalEnum(status, Set.of("PENDING", "NEEDS_INFO", "APPROVED", "REJECTED")), optionalEnum(status, Set.of("PENDING", "NEEDS_INFO", "APPROVED", "REJECTED")), Math.max(1, Math.min(size, 100)), (long) (Math.max(1, page) - 1) * Math.max(1, Math.min(size, 100)));
    }

    public List<CounselorApplicationView> counselorApplications(AuthenticatedUser actor, String status, int page, int size) {
        requireAdmin(actor);
        return jdbc.query("SELECT id, applicant_id, status, reviewer_id, review_note, created_at, updated_at FROM counselor_application WHERE (? IS NULL OR status = ?) ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
                (rs, row) -> new CounselorApplicationView(Long.toString(rs.getLong("id")), Long.toString(rs.getLong("applicant_id")), rs.getString("status"), rs.getObject("reviewer_id", Long.class), rs.getString("review_note"), rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant()),
                optionalEnum(status, Set.of("PENDING", "NEEDS_INFO", "APPROVED", "REJECTED")), optionalEnum(status, Set.of("PENDING", "NEEDS_INFO", "APPROVED", "REJECTED")), Math.max(1, Math.min(size, 100)), (long) (Math.max(1, page) - 1) * Math.max(1, Math.min(size, 100)));
    }

    public ReportView report(long reportId, AuthenticatedUser actor) {
        requireModerator(actor);
        return jdbc.query("SELECT id, reporter_id, target_type, target_id, reason_code, status, resolution, created_at, updated_at FROM report WHERE id = ?",
                (rs, row) -> new ReportView(Long.toString(rs.getLong("id")), Long.toString(rs.getLong("reporter_id")), rs.getString("target_type"), Long.toString(rs.getLong("target_id")), rs.getString("reason_code"), rs.getString("status"), rs.getString("resolution"), rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant()), reportId).stream().findFirst().orElseThrow(() -> new BusinessException(AdminErrorCode.NOT_FOUND, "report"));
    }

    @Transactional
    public ReportView reportAction(long reportId, AuthenticatedUser actor, String action, String reason) {
        requireModerator(actor);
        String normalizedAction = required(action, 20).toUpperCase(Locale.ROOT);
        String normalizedReason = required(reason, 1000);
        ReportView current = report(reportId, actor);
        if (Set.of("RESOLVED", "DISMISSED").contains(current.status())) throw new BusinessException(AdminErrorCode.CONFLICT, "report finalized");
        String next = switch (normalizedAction) { case "RESOLVE" -> "RESOLVED"; case "DISMISS" -> "DISMISSED"; case "ESCALATE" -> "PROCESSING"; default -> throw new BusinessException(AdminErrorCode.INVALID_REQUEST, "report action"); };
        int changed = jdbc.update("UPDATE report SET status = ?, resolved_by = ?, resolved_at = ?, resolution = ?, updated_at = ? WHERE id = ? AND status IN ('PENDING','PROCESSING')", next, actor.userId(), "PROCESSING".equals(next) ? null : Instant.now(), normalizedReason, Instant.now(), reportId);
        if (changed != 1) throw new BusinessException(AdminErrorCode.CONFLICT, "report status");
        if ("ESCALATE".equals(normalizedAction)) {
            jdbc.update("UPDATE moderation_case SET status = 'ESCALATED', assigned_to = ?, updated_at = ? WHERE resource_type = ? AND resource_id = ? AND status NOT IN ('RESOLVED','CLOSED')", actor.userId(), Instant.now(), current.targetType(), Long.parseLong(current.targetId()));
        }
        audit(actor, "ADMIN_REPORT_" + normalizedAction, "REPORT", reportId, AuditResult.SUCCESS, null);
        return report(reportId, actor);
    }

    public List<AuditLogView> auditLogs(AuthenticatedUser actor, Long actorId, String resourceType, int page, int size) {
        requireAdmin(actor);
        String type = resourceType == null || resourceType.isBlank() ? null : required(resourceType, 64).toUpperCase(Locale.ROOT);
        return jdbc.query("SELECT id, trace_id, span_id, actor_id, action, resource_type, resource_id, result, error_code, occurred_at FROM audit_log WHERE (? IS NULL OR actor_id = ?) AND (? IS NULL OR resource_type = ?) ORDER BY occurred_at DESC, id DESC LIMIT ? OFFSET ?",
                (rs, row) -> new AuditLogView(rs.getLong("id"), rs.getString("trace_id"), rs.getString("span_id"), rs.getObject("actor_id", Long.class), rs.getString("action"), rs.getString("resource_type"), rs.getString("resource_id"), rs.getString("result"), rs.getString("error_code"), rs.getTimestamp("occurred_at").toInstant()), actorId, actorId, type, type, Math.max(1, Math.min(size, 100)), (long) (Math.max(1, page) - 1) * Math.max(1, Math.min(size, 100)));
    }

    public List<UnlockView> unlockRequests(AuthenticatedUser actor, int page, int size) {
        requireSuperAdmin(actor);
        return jdbc.query("SELECT id, crisis_event_id, requester_id, status, reviewer_id, reviewed_at, expires_at, created_at FROM identity_unlock_request ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
                (rs, row) -> new UnlockView(Long.toString(rs.getLong("id")), Long.toString(rs.getLong("crisis_event_id")), Long.toString(rs.getLong("requester_id")), rs.getString("status"), rs.getObject("reviewer_id", Long.class), rs.getTimestamp("reviewed_at") == null ? null : rs.getTimestamp("reviewed_at").toInstant(), rs.getTimestamp("expires_at") == null ? null : rs.getTimestamp("expires_at").toInstant(), rs.getTimestamp("created_at").toInstant()), Math.max(1, Math.min(size, 100)), (long) (Math.max(1, page) - 1) * Math.max(1, Math.min(size, 100)));
    }

    private void verifyHighRisk(AuthenticatedUser actor, String token, String operation, String reason) {
        requireSuperAdmin(actor);
        String normalizedReason = required(reason, 1000);
        try {
            reauth.verify(token, actor.userId(), operation);
        } catch (RuntimeException ex) {
            denied(actor, "ADMIN_" + operation + "_DENIED", "ADMIN", actor.userId(), AuthErrorCode.REAUTH_TOKEN_INVALID.code());
            throw new BusinessException(AuthErrorCode.REAUTH_TOKEN_INVALID, "reauthentication");
        }
        if (normalizedReason.isBlank()) throw new BusinessException(AdminErrorCode.INVALID_REQUEST, "reason");
    }

    private void guardTarget(AuthenticatedUser actor, long targetUserId) {
        if (targetUserId <= 0 || targetUserId == actor.userId()) throw new BusinessException(AdminErrorCode.ACCESS_DENIED, "self administration");
        if (jdbc.queryForObject("SELECT COUNT(*) FROM user_role ur JOIN role r ON r.id = ur.role_id WHERE ur.user_id = ? AND ur.revoked_at IS NULL AND r.code = 'SUPER_ADMIN'", Integer.class, targetUserId) > 0) throw new BusinessException(AdminErrorCode.ACCESS_DENIED, "super admin target");
    }

    private void requireAdmin(AuthenticatedUser actor) {
        if (actor == null || !actor.hasAnyRole("ADMIN", "SUPER_ADMIN")) throw new BusinessException(AdminErrorCode.ACCESS_DENIED, "admin role");
    }

    private void requireModerator(AuthenticatedUser actor) {
        if (actor == null || !actor.hasAnyRole("VOLUNTEER", "ADMIN", "SUPER_ADMIN")) throw new BusinessException(AdminErrorCode.ACCESS_DENIED, "moderator role");
    }

    private void requireSuperAdmin(AuthenticatedUser actor) {
        if (actor == null || !actor.hasRole("SUPER_ADMIN")) throw new BusinessException(AdminErrorCode.ACCESS_DENIED, "super admin role");
    }

    private String validRole(String role) {
        String value = required(role, 40).toUpperCase(Locale.ROOT);
        if (!ROLE_CODES.contains(value)) throw new BusinessException(AdminErrorCode.INVALID_REQUEST, "role");
        return value;
    }

    private String normalizeOperation(String operation) {
        String value = required(operation, 50).toUpperCase(Locale.ROOT);
        if (!reauth.allowedOperations().contains(value)) throw new BusinessException(AdminErrorCode.INVALID_REQUEST, "operation");
        return value;
    }

    private void audit(AuthenticatedUser actor, String action, String resourceType, long resourceId, AuditResult result, String error) {
        audit.writeWithBusinessTransaction(new AuditEvent(traceId(), TraceId.generate().value().substring(0, 16), actor.userId(), roleSnapshot(actor.roles()), action, resourceType, Long.toString(resourceId), result, error, 0L, Instant.now()));
    }

    private void denied(AuthenticatedUser actor, String action, String resourceType, long resourceId, String error) {
        audit.writeRejectedOperation(new AuditEvent(traceId(), TraceId.generate().value().substring(0, 16), actor.userId(), roleSnapshot(actor.roles()), action, resourceType, Long.toString(resourceId), AuditResult.DENIED, error, 0L, Instant.now()));
    }

    private String traceId() { return traceContext.currentTraceId().orElseGet(TraceId::generate).value(); }
    private static String roleSnapshot(Set<String> roles) { return roles.stream().sorted().map(r -> "\"" + r + "\"").reduce("[", (a, r) -> a.equals("[") ? a + r : a + "," + r) + "]"; }
    private long count(String table, String condition) { return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE " + condition, Long.class); }
    private static String required(String value, int max) { if (value == null || value.isBlank() || value.trim().length() > max) throw new BusinessException(AdminErrorCode.INVALID_REQUEST, "text"); return value.trim(); }
    private static String optionalEnum(String value, Set<String> allowed) { if (value == null || value.isBlank()) return null; String normalized = value.trim().toUpperCase(Locale.ROOT); if (!allowed.contains(normalized)) throw new BusinessException(AdminErrorCode.INVALID_REQUEST, "filter"); return normalized; }
    private static String normalizeEmail(String email) { String value = required(email, 254).toLowerCase(Locale.ROOT); if (!value.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) throw new BusinessException(AdminErrorCode.INVALID_REQUEST, "email"); return value; }
    private static String generatePassword() { char[] out = new char[20]; for (int i = 0; i < out.length; i++) out[i] = PASSWORD_ALPHABET[RANDOM.nextInt(PASSWORD_ALPHABET.length)]; return new String(out); }
    private static Set<String> splitRoles(String roles) { return roles == null || roles.isBlank() ? Set.of() : Set.of(roles.split(",")); }

    public record DashboardView(long moderationQueue, long openReports, long openCrises, long volunteerApplications, long counselorApplications, long pendingAppointments) { }
    public record UserView(String id, String email, String nickname, String status, Set<String> roles, boolean mustChangePassword, Instant createdAt) { }
    public record ReauthView(String token, Instant expiresAt, String operation) { }
    public record VolunteerApplicationView(String id, String applicantId, String status, Long reviewerId, String reviewNote, Instant createdAt, Instant updatedAt) { }
    public record CounselorApplicationView(String id, String applicantId, String status, Long reviewerId, String reviewNote, Instant createdAt, Instant updatedAt) { }
    public record ReportView(String id, String reporterId, String targetType, String targetId, String reasonCode, String status, String resolution, Instant createdAt, Instant updatedAt) { }
    public record AuditLogView(long id, String traceId, String spanId, Long actorId, String action, String resourceType, String resourceId, String result, String errorCode, Instant occurredAt) { }
    public record UnlockView(String id, String crisisEventId, String requesterId, String status, Long reviewerId, Instant reviewedAt, Instant expiresAt, Instant createdAt) { }
}
