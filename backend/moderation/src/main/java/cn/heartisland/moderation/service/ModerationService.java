package cn.heartisland.moderation.service;

import cn.heartisland.common.core.event.ContentCreatedEvent;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.crypto.envelope.Aad;
import cn.heartisland.common.crypto.envelope.EnvelopeCryptoService;
import cn.heartisland.common.log.audit.AuditEvent;
import cn.heartisland.common.log.audit.AuditResult;
import cn.heartisland.common.log.audit.TransactionalAuditService;
import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.common.security.token.ReauthTokenService;
import cn.heartisland.common.web.error.BusinessException;
import cn.heartisland.moderation.ModerationErrorCode;
import cn.heartisland.user.session.RefreshSessionService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.LongSupplier;

public class ModerationService {
    private static final Set<String> TERMINAL_CASES = Set.of("RESOLVED", "CLOSED");
    private final JdbcTemplate jdbc;
    private final LongSupplier ids;
    private final TransactionalAuditService audit;
    private final TraceContextView traceContext;
    private final RefreshSessionService sessions;
    private final EnvelopeCryptoService crypto;
    private final ReauthTokenService reauthTokens;

    public ModerationService(JdbcTemplate jdbc, LongSupplier ids, TransactionalAuditService audit,
                             TraceContextView traceContext, RefreshSessionService sessions,
                             EnvelopeCryptoService crypto, ReauthTokenService reauthTokens) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.audit = audit;
        this.traceContext = traceContext;
        this.sessions = sessions;
        this.crypto = crypto;
        this.reauthTokens = reauthTokens;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void detect(ContentCreatedEvent event) {
        List<Rule> rules = jdbc.query("""
                SELECT id, pattern, risk_level, action FROM detection_rule
                 WHERE enabled = 1 ORDER BY priority ASC, id ASC
                """, (rs, row) -> new Rule(rs.getLong("id"), rs.getString("pattern"),
                rs.getString("risk_level"), rs.getString("action")));
        Rule selected = null;
        for (Rule rule : rules) {
            if (event.content().toLowerCase(Locale.ROOT).contains(rule.pattern().toLowerCase(Locale.ROOT))) {
                jdbc.update("""
                        INSERT INTO detection_hit (id, rule_id, resource_type, resource_id, matched_fragment_hash,
                            risk_level, created_at, trace_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """, ids.getAsLong(), rule.id(), event.resourceType(), event.resourceId(),
                        hash(rule.pattern()), rule.riskLevel(), Instant.now(), traceId());
                if (selected == null || rank(rule.riskLevel()) > rank(selected.riskLevel())) selected = rule;
            }
        }
        if (selected == null) return;
        setContentState(event.resourceType(), event.resourceId(), selected.action());
        long caseId = createOrReuseCase(event.resourceType(), event.resourceId(), "RULE", selected.riskLevel());
        if ("CRISIS".equals(selected.action())) createOrReuseCrisis(event.resourceType(), event.resourceId(), selected.riskLevel(),
                "内容规则命中危机风险，等待人工评估");
        writeAudit(null, Set.of("SYSTEM_MODERATION"), "CONTENT_RULE_MATCHED", event.resourceType(), event.resourceId());
    }

    @Transactional
    public ReportView report(long reporterId, Set<String> roles, String targetType, long targetId,
                             String reasonCode, String description) {
        String type = normalizeType(targetType);
        if (!targetExists(type, targetId) || reporterId == targetId && "USER".equals(type)) {
            throw new BusinessException(ModerationErrorCode.TARGET_NOT_FOUND, "report target");
        }
        if (reasonCode == null || reasonCode.isBlank() || reasonCode.trim().length() > 30
                || description != null && description.trim().length() > 1000) {
            throw new BusinessException(ModerationErrorCode.REPORT_INVALID, "report fields");
        }
        String reason = reasonCode.trim().toUpperCase(Locale.ROOT);
        var existing = jdbc.query("""
                SELECT id, target_type, target_id, reason_code, status FROM report
                 WHERE reporter_id = ? AND target_type = ? AND target_id = ? AND reason_code = ?
                   AND status IN ('PENDING','PROCESSING') ORDER BY id DESC LIMIT 1
                """, (rs, row) -> new ReportView(Long.toString(rs.getLong("id")), rs.getString("target_type"),
                Long.toString(rs.getLong("target_id")), rs.getString("reason_code"), rs.getString("status")),
                reporterId, type, targetId, reason).stream().findFirst();
        if (existing.isPresent()) return existing.get();
        long id = ids.getAsLong();
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO report (id, reporter_id, target_type, target_id, reason_code, description, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 'PENDING', ?, ?)
                """, id, reporterId, type, targetId, reason, description == null ? null : description.trim(), now, now);
        createOrReuseCase(type, targetId, "REPORT", "MEDIUM");
        writeAudit(reporterId, roles, "REPORT_SUBMITTED", type, targetId);
        return new ReportView(Long.toString(id), type, Long.toString(targetId), reason, "PENDING");
    }

    public List<CaseView> queue(String status, Set<String> roles) {
        requireModerator(roles);
        String requested = status == null || status.isBlank() ? "PENDING" : status.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("PENDING", "IN_REVIEW", "ESCALATED", "RESOLVED", "CLOSED").contains(requested)) {
            throw new BusinessException(ModerationErrorCode.REPORT_INVALID, "case status");
        }
        return jdbc.query("""
                SELECT id, resource_type, resource_id, source, risk_level, status, assigned_to, created_at
                  FROM moderation_case WHERE status = ? ORDER BY created_at ASC, id ASC LIMIT 100
                """, (rs, row) -> new CaseView(Long.toString(rs.getLong("id")), rs.getString("resource_type"),
                Long.toString(rs.getLong("resource_id")), rs.getString("source"), rs.getString("risk_level"),
                rs.getString("status"), rs.getObject("assigned_to", Long.class), rs.getTimestamp("created_at").toInstant()), requested);
    }

    public CaseDetail caseDetail(long caseId, Set<String> roles) {
        requireModerator(roles);
        CaseView item = jdbc.query("SELECT id, resource_type, resource_id, source, risk_level, status, assigned_to, created_at FROM moderation_case WHERE id = ?",
                (rs, row) -> new CaseView(Long.toString(rs.getLong("id")), rs.getString("resource_type"), Long.toString(rs.getLong("resource_id")),
                        rs.getString("source"), rs.getString("risk_level"), rs.getString("status"), rs.getObject("assigned_to", Long.class), rs.getTimestamp("created_at").toInstant()), caseId)
                .stream().findFirst().orElseThrow(() -> new BusinessException(ModerationErrorCode.CASE_NOT_FOUND, "case id"));
        String content = contentFor(item.resourceType(), Long.parseLong(item.resourceId()));
        return new CaseDetail(item, content);
    }

    @Transactional
    public CaseView action(long caseId, AuthenticatedUser actor, String action, String reason) {
        requireModerator(actor.roles());
        if (reason == null || reason.isBlank() || reason.trim().length() > 1000) {
            throw new BusinessException(ModerationErrorCode.REPORT_INVALID, "action reason");
        }
        CaseRow row = jdbc.query("SELECT id, resource_type, resource_id, risk_level, status FROM moderation_case WHERE id = ? FOR UPDATE",
                (rs, n) -> new CaseRow(rs.getLong("id"), rs.getString("resource_type"), rs.getLong("resource_id"), rs.getString("risk_level"), rs.getString("status")), caseId)
                .stream().findFirst().orElseThrow(() -> new BusinessException(ModerationErrorCode.CASE_NOT_FOUND, "case id"));
        if (TERMINAL_CASES.contains(row.status())) throw new BusinessException(ModerationErrorCode.CASE_CONFLICT, "case finalized");
        String normalized = action == null ? "" : action.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("APPROVE", "REJECT", "DELETE", "CRISIS").contains(normalized)) {
            throw new BusinessException(ModerationErrorCode.REPORT_INVALID, "action");
        }
        if (actor.hasRole("VOLUNTEER") && !actor.hasAnyRole("ADMIN", "SUPER_ADMIN") && "CRISIS".equals(normalized)) {
            throw new BusinessException(ModerationErrorCode.MODERATION_ACCESS_DENIED, "volunteer cannot escalate crisis");
        }
        String next = "CRISIS".equals(normalized) ? "ESCALATED" : "RESOLVED";
        jdbc.update("UPDATE moderation_case SET status = ?, assigned_to = ?, resolved_at = ?, updated_at = ? WHERE id = ?",
                next, actor.userId(), "RESOLVED".equals(next) ? Instant.now() : null, Instant.now(), caseId);
        String contentState = normalized.equals("APPROVE") ? "APPROVE" : normalized.equals("CRISIS") ? "CRISIS" : "DELETE";
        setContentState(row.resourceType(), row.resourceId(), contentState);
        jdbc.update("INSERT INTO moderation_action (id, case_id, actor_id, action, reason, result, created_at, trace_id) VALUES (?, ?, ?, ?, ?, 'SUCCESS', ?, ?)",
                ids.getAsLong(), caseId, actor.userId(), normalized, reason.trim(), Instant.now(), traceId());
        jdbc.update("UPDATE report SET status = ?, resolved_by = ?, resolved_at = ?, resolution = ?, updated_at = ? WHERE target_type = ? AND target_id = ? AND status IN ('PENDING','PROCESSING')",
                "CRISIS".equals(normalized) ? "PROCESSING" : "RESOLVED", actor.userId(), "CRISIS".equals(normalized) ? null : Instant.now(), reason.trim(), Instant.now(), row.resourceType(), row.resourceId());
        if ("CRISIS".equals(normalized)) createOrReuseCrisis(row.resourceType(), row.resourceId(), row.riskLevel(), reason.trim());
        writeAudit(actor.userId(), actor.roles(), "MODERATION_" + normalized, row.resourceType(), row.resourceId());
        return queue("ESCALATED".equals(next) ? "ESCALATED" : "RESOLVED", actor.roles()).stream().filter(i -> Long.parseLong(i.id()) == caseId).findFirst().orElse(new CaseView(Long.toString(caseId), row.resourceType(), Long.toString(row.resourceId()), "", row.riskLevel(), next, actor.userId(), Instant.now()));
    }

    @Transactional
    public void mute(long targetUserId, AuthenticatedUser actor, int hours, String reason) {
        if (!(actor.hasAnyRole("VOLUNTEER", "ADMIN", "SUPER_ADMIN")) || hours < 1 || hours > 720
                || reason == null || reason.isBlank() || reason.trim().length() > 1000) {
            throw new BusinessException(ModerationErrorCode.SANCTION_INVALID, "mute request");
        }
        if (actor.hasRole("VOLUNTEER") && !actor.hasAnyRole("ADMIN", "SUPER_ADMIN") && !Set.of(1, 12, 24).contains(hours)) {
            throw new BusinessException(ModerationErrorCode.SANCTION_INVALID, "volunteer duration");
        }
        requireUser(targetUserId);
        Instant now = Instant.now();
        jdbc.update("INSERT INTO user_sanction (id, user_id, type, starts_at, ends_at, reason, status, issued_by, created_at) VALUES (?, ?, 'MUTE', ?, ?, ?, 'ACTIVE', ?, ?)",
                ids.getAsLong(), targetUserId, now, now.plusSeconds(hours * 3600L), reason.trim(), actor.userId(), now);
        writeAudit(actor.userId(), actor.roles(), "USER_MUTED", "USER", targetUserId);
    }

    @Transactional
    public void ban(long targetUserId, AuthenticatedUser actor, String reason) {
        if (!actor.hasAnyRole("ADMIN", "SUPER_ADMIN") || reason == null || reason.isBlank() || reason.trim().length() > 1000) {
            throw new BusinessException(ModerationErrorCode.MODERATION_ACCESS_DENIED, "ban permission or reason");
        }
        requireUser(targetUserId);
        Instant now = Instant.now();
        jdbc.update("INSERT INTO user_sanction (id, user_id, type, starts_at, ends_at, reason, status, issued_by, created_at) VALUES (?, ?, 'BAN', ?, NULL, ?, 'ACTIVE', ?, ?)",
                ids.getAsLong(), targetUserId, now, reason.trim(), actor.userId(), now);
        jdbc.update("UPDATE app_user SET status = 'BANNED', token_version = token_version + 1, updated_at = ? WHERE id = ? AND deleted = 0", now, targetUserId);
        sessions.revokeAll(targetUserId);
        writeAudit(actor.userId(), actor.roles(), "USER_BANNED", "USER", targetUserId);
    }

    public List<CrisisView> crises(String status, Set<String> roles) {
        if (!roles.contains("VOLUNTEER") && !roles.contains("COUNSELOR") && !roles.contains("ADMIN") && !roles.contains("SUPER_ADMIN"))
            throw new BusinessException(AuthErrorCode.ACCESS_DENIED, "crisis access");
        String requested = status == null || status.isBlank() ? "OPEN" : status.trim().toUpperCase(Locale.ROOT);
        return jdbc.query("SELECT id, source_type, source_id, risk_level, status, summary, owner_admin_id, created_at FROM crisis_event WHERE status = ? ORDER BY created_at ASC, id ASC LIMIT 100",
                (rs, row) -> new CrisisView(Long.toString(rs.getLong("id")), rs.getString("source_type"), Long.toString(rs.getLong("source_id")), rs.getString("risk_level"), rs.getString("status"), rs.getString("summary"), rs.getObject("owner_admin_id", Long.class), rs.getTimestamp("created_at").toInstant()), requested);
    }

    @Transactional
    public CrisisView addNote(long eventId, AuthenticatedUser actor, String content, boolean escalate) {
        if (!actor.hasAnyRole("VOLUNTEER", "COUNSELOR", "ADMIN", "SUPER_ADMIN") || content == null || content.isBlank() || content.trim().length() > 2000)
            throw new BusinessException(ModerationErrorCode.MODERATION_ACCESS_DENIED, "crisis note");
        CrisisView event = crises("OPEN", actor.roles()).stream().filter(c -> Long.parseLong(c.id()) == eventId).findFirst()
                .orElseGet(() -> crises("ASSESSING", actor.roles()).stream().filter(c -> Long.parseLong(c.id()) == eventId).findFirst()
                        .orElseGet(() -> crises("ESCALATED", actor.roles()).stream().filter(c -> Long.parseLong(c.id()) == eventId).findFirst().orElse(null)));
        if (event == null) throw new BusinessException(ModerationErrorCode.CRISIS_NOT_FOUND, "event id");
        jdbc.update("INSERT INTO crisis_event_note (id, crisis_event_id, author_id, author_role, content, created_at, trace_id) VALUES (?, ?, ?, ?, ?, ?, ?)",
                ids.getAsLong(), eventId, actor.userId(), actor.roles().contains("ADMIN") ? "ADMIN" : actor.roles().contains("COUNSELOR") ? "COUNSELOR" : "VOLUNTEER", content.trim(), Instant.now(), traceId());
        jdbc.update("UPDATE crisis_event SET status = ?, owner_admin_id = COALESCE(owner_admin_id, ?), updated_at = ? WHERE id = ? AND status IN ('OPEN','ASSESSING','ESCALATED')",
                escalate ? "ESCALATED" : "ASSESSING", actor.hasAnyRole("ADMIN", "SUPER_ADMIN") ? actor.userId() : null, Instant.now(), eventId);
        writeAudit(actor.userId(), actor.roles(), escalate ? "CRISIS_ESCALATED" : "CRISIS_NOTE_ADDED", "CRISIS_EVENT", eventId);
        return crises(escalate ? "ESCALATED" : "ASSESSING", actor.roles()).stream().filter(c -> Long.parseLong(c.id()) == eventId).findFirst().orElse(event);
    }

    @Transactional
    public UnlockRequestView requestUnlock(AuthenticatedUser actor, long crisisEventId, String reason) {
        if (!actor.hasAnyRole("ADMIN", "SUPER_ADMIN") || reason == null || reason.isBlank() || reason.trim().length() > 1000) {
            throw new BusinessException(ModerationErrorCode.MODERATION_ACCESS_DENIED, "identity unlock request");
        }
        UnlockScope scope = jdbc.query("SELECT source_type, source_id, status FROM crisis_event WHERE id = ?",
                (rs, row) -> new UnlockScope(rs.getString("source_type"), rs.getLong("source_id"), rs.getString("status")), crisisEventId)
                .stream().findFirst().orElseThrow(() -> new BusinessException(ModerationErrorCode.CRISIS_NOT_FOUND, "crisis event"));
        if (Set.of("RESOLVED", "CLOSED").contains(scope.status()) || !Set.of("POST", "COMMENT").contains(scope.resourceType())
                || jdbc.queryForObject("SELECT COUNT(*) FROM anonymous_identity_link WHERE resource_type = ? AND resource_id = ?", Integer.class, scope.resourceType(), scope.resourceId()) != 1) {
            throw new BusinessException(ModerationErrorCode.MODERATION_ACCESS_DENIED, "identity unlock scope");
        }
        var existing = jdbc.query("SELECT id, crisis_event_id, requester_id, status, expires_at FROM identity_unlock_request WHERE crisis_event_id = ? AND requester_id = ? AND status IN ('PENDING','APPROVED') ORDER BY id DESC LIMIT 1",
                (rs, row) -> new UnlockRequestView(Long.toString(rs.getLong("id")), rs.getLong("crisis_event_id"), rs.getLong("requester_id"), rs.getString("status"), rs.getTimestamp("expires_at") == null ? null : rs.getTimestamp("expires_at").toInstant()), crisisEventId, actor.userId()).stream().findFirst();
        if (existing.isPresent()) return existing.get();
        long id = ids.getAsLong();
        Instant now = Instant.now();
        jdbc.update("INSERT INTO identity_unlock_request (id, crisis_event_id, requester_id, reason, status, created_at, updated_at) VALUES (?, ?, ?, ?, 'PENDING', ?, ?)",
                id, crisisEventId, actor.userId(), reason.trim(), now, now);
        writeAudit(actor.userId(), actor.roles(), "IDENTITY_UNLOCK_REQUESTED", "IDENTITY_UNLOCK_REQUEST", id);
        return new UnlockRequestView(Long.toString(id), crisisEventId, actor.userId(), "PENDING", null);
    }

    public UnlockRequestView unlockRequest(long requestId, AuthenticatedUser actor) {
        UnlockRequestView result = jdbc.query("SELECT id, crisis_event_id, requester_id, status, expires_at FROM identity_unlock_request WHERE id = ?",
                (rs, row) -> new UnlockRequestView(Long.toString(rs.getLong("id")), rs.getLong("crisis_event_id"), rs.getLong("requester_id"), rs.getString("status"), rs.getTimestamp("expires_at") == null ? null : rs.getTimestamp("expires_at").toInstant()), requestId)
                .stream().findFirst().orElseThrow(() -> new BusinessException(ModerationErrorCode.CASE_NOT_FOUND, "unlock request"));
        if (result.requesterId() != actor.userId() && !actor.hasRole("SUPER_ADMIN"))
            throw new BusinessException(AuthErrorCode.ACCESS_DENIED, "unlock request owner");
        return result;
    }

    @Transactional
    public UnlockRequestView approveUnlock(long requestId, AuthenticatedUser actor, String reauthToken, String note) {
        if (!actor.hasRole("SUPER_ADMIN")) throw new BusinessException(ModerationErrorCode.MODERATION_ACCESS_DENIED, "super admin approval");
        try {
            reauthTokens.verify(reauthToken, actor.userId(), "IDENTITY_UNLOCK_APPROVE");
        } catch (RuntimeException ex) {
            throw new BusinessException(AuthErrorCode.REAUTH_TOKEN_INVALID, "identity unlock reauthentication");
        }
        UnlockScope scope = jdbc.query("""
                SELECT r.id, r.status, r.requester_id, c.source_type, c.source_id
                  FROM identity_unlock_request r JOIN crisis_event c ON c.id = r.crisis_event_id
                 WHERE r.id = ? FOR UPDATE
                """, (rs, row) -> new UnlockScope(rs.getString("source_type"), rs.getLong("source_id"), rs.getString("status")), requestId)
                .stream().findFirst().orElseThrow(() -> new BusinessException(ModerationErrorCode.CASE_NOT_FOUND, "unlock request"));
        if (!"PENDING".equals(scope.status())) throw new BusinessException(ModerationErrorCode.CASE_CONFLICT, "unlock request finalized");
        Instant expires = Instant.now().plusSeconds(600);
        jdbc.update("UPDATE identity_unlock_request SET status = 'APPROVED', reviewer_id = ?, review_note = ?, reviewed_at = ?, expires_at = ?, updated_at = ? WHERE id = ? AND status = 'PENDING'",
                actor.userId(), note == null ? null : note.trim(), Instant.now(), expires, Instant.now(), requestId);
        jdbc.update("INSERT INTO identity_unlock_grant (id, request_id, grantee_id, resource_type, resource_id, expires_at) VALUES (?, ?, ?, ?, ?, ?)",
                ids.getAsLong(), requestId, jdbc.queryForObject("SELECT requester_id FROM identity_unlock_request WHERE id = ?", Long.class, requestId), scope.resourceType(), scope.resourceId(), expires);
        writeAudit(actor.userId(), actor.roles(), "IDENTITY_UNLOCK_APPROVED", "IDENTITY_UNLOCK_REQUEST", requestId);
        return unlockRequest(requestId, actor);
    }

    @Transactional
    public IdentityView viewUnlock(long requestId, AuthenticatedUser actor) {
        if (!actor.hasAnyRole("ADMIN", "SUPER_ADMIN")) throw new BusinessException(ModerationErrorCode.MODERATION_ACCESS_DENIED, "identity view role");
        GrantRow grant = jdbc.query("SELECT g.id, g.grantee_id, g.resource_type, g.resource_id, g.expires_at, r.status FROM identity_unlock_grant g JOIN identity_unlock_request r ON r.id = g.request_id WHERE g.request_id = ? FOR UPDATE",
                (rs, row) -> new GrantRow(rs.getLong("id"), rs.getLong("grantee_id"), rs.getString("resource_type"), rs.getLong("resource_id"), rs.getTimestamp("expires_at").toInstant(), rs.getString("status")), requestId)
                .stream().findFirst().orElseThrow(() -> new BusinessException(ModerationErrorCode.CASE_NOT_FOUND, "unlock grant"));
        if (grant.granteeId() != actor.userId())
            throw new BusinessException(AuthErrorCode.ACCESS_DENIED, "unlock grant grantee");
        String result = "SUCCESS";
        Long revealed = null;
        if (!"APPROVED".equals(grant.status()) || grant.expiresAt().isBefore(Instant.now())
                || jdbc.queryForObject("SELECT consumed_at IS NOT NULL FROM identity_unlock_grant WHERE id = ?", Boolean.class, grant.id())) {
            result = grant.expiresAt().isBefore(Instant.now()) ? "EXPIRED" : "DENIED";
        } else {
            try {
                byte[] packed = jdbc.queryForObject("SELECT ciphertext FROM anonymous_identity_link WHERE resource_type = ? AND resource_id = ?", byte[].class, grant.resourceType(), grant.resourceId());
                byte[] clear = crypto.decryptPacked(packed, new Aad("anonymous-" + grant.resourceType().toLowerCase(Locale.ROOT) + "-identity", grant.resourceId(), "user-id-binding"));
                revealed = Long.parseLong(new String(clear, StandardCharsets.UTF_8));
            } catch (RuntimeException ex) {
                result = "DECRYPT_FAILED";
            }
        }
        Instant now = Instant.now();
        jdbc.update("UPDATE identity_unlock_grant SET consumed_at = ?, consumed_trace_id = ? WHERE id = ? AND consumed_at IS NULL", now, traceId(), grant.id());
        jdbc.update("UPDATE identity_unlock_request SET status = ?, updated_at = ? WHERE id = ? AND status = 'APPROVED'", "SUCCESS".equals(result) ? "CONSUMED" : "EXPIRED".equals(result) ? "EXPIRED" : "CONSUMED", now, requestId);
        jdbc.update("INSERT INTO identity_unlock_view (id, grant_id, viewer_id, resource_type, resource_id, viewed_at, trace_id, result) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                ids.getAsLong(), grant.id(), actor.userId(), grant.resourceType(), grant.resourceId(), now, traceId(), result);
        writeAudit(actor.userId(), actor.roles(), "IDENTITY_UNLOCK_VIEWED", "IDENTITY_UNLOCK_GRANT", grant.id());
        return new IdentityView(Long.toString(requestId), grant.resourceType(), Long.toString(grant.resourceId()), revealed, result);
    }

    private long createOrReuseCase(String type, long resourceId, String source, String risk) {
        var current = jdbc.queryForList("SELECT id FROM moderation_case WHERE resource_type = ? AND resource_id = ? AND status IN ('PENDING','IN_REVIEW','ESCALATED') ORDER BY id DESC LIMIT 1", Long.class, type, resourceId).stream().findFirst();
        if (current.isPresent()) return current.get();
        long id = ids.getAsLong();
        Instant now = Instant.now();
        jdbc.update("INSERT INTO moderation_case (id, resource_type, resource_id, source, risk_level, status, created_at, updated_at) VALUES (?, ?, ?, ?, ?, 'PENDING', ?, ?)", id, type, resourceId, source, risk, now, now);
        return id;
    }

    private void createOrReuseCrisis(String type, long resourceId, String risk, String summary) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM crisis_event WHERE source_type = ? AND source_id = ? AND status NOT IN ('RESOLVED','CLOSED')", Integer.class, type, resourceId) == 0) {
            Instant now = Instant.now();
            jdbc.update("INSERT INTO crisis_event (id, source_type, source_id, risk_level, status, summary, created_at, updated_at) VALUES (?, ?, ?, ?, 'OPEN', ?, ?, ?)", ids.getAsLong(), type, resourceId, risk, summary, now, now);
        }
    }

    private void setContentState(String type, long id, String action) {
        if ("POST".equals(type)) {
            if ("APPROVE".equals(action)) jdbc.update("UPDATE post SET visibility = 'PUBLIC', moderation_status = 'PASSED', updated_at = ? WHERE id = ?", Instant.now(), id);
            else if ("CRISIS".equals(action)) jdbc.update("UPDATE post SET visibility = 'ISOLATED', moderation_status = 'CRISIS', updated_at = ? WHERE id = ?", Instant.now(), id);
            else jdbc.update("UPDATE post SET visibility = 'DELETED', moderation_status = 'REJECTED', updated_at = ? WHERE id = ?", Instant.now(), id);
        } else if ("COMMENT".equals(type)) {
            if ("APPROVE".equals(action)) jdbc.update("UPDATE comment SET visibility = 'PUBLIC', moderation_status = 'PASSED', updated_at = ? WHERE id = ?", Instant.now(), id);
            else if ("CRISIS".equals(action)) jdbc.update("UPDATE comment SET visibility = 'ISOLATED', moderation_status = 'CRISIS', updated_at = ? WHERE id = ?", Instant.now(), id);
            else jdbc.update("UPDATE comment SET visibility = 'DELETED', moderation_status = 'REJECTED', updated_at = ? WHERE id = ?", Instant.now(), id);
        }
    }

    private boolean targetExists(String type, long id) {
        return switch (type) {
            case "POST" -> jdbc.queryForObject("SELECT COUNT(*) FROM post WHERE id = ?", Integer.class, id) == 1;
            case "COMMENT" -> jdbc.queryForObject("SELECT COUNT(*) FROM comment WHERE id = ?", Integer.class, id) == 1;
            case "USER" -> jdbc.queryForObject("SELECT COUNT(*) FROM app_user WHERE id = ? AND deleted = 0", Integer.class, id) == 1;
            default -> false;
        };
    }

    private String contentFor(String type, long id) {
        return switch (type) {
            case "POST" -> jdbc.queryForObject("SELECT content FROM post WHERE id = ?", String.class, id);
            case "COMMENT" -> jdbc.queryForObject("SELECT content FROM comment WHERE id = ?", String.class, id);
            default -> null;
        };
    }

    private void requireUser(long id) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM app_user WHERE id = ? AND deleted = 0", Integer.class, id) != 1)
            throw new BusinessException(ModerationErrorCode.TARGET_NOT_FOUND, "user id");
    }

    private void requireModerator(Set<String> roles) {
        if (!roles.contains("VOLUNTEER") && !roles.contains("ADMIN") && !roles.contains("SUPER_ADMIN"))
            throw new BusinessException(ModerationErrorCode.MODERATION_ACCESS_DENIED, "moderation role");
    }

    private String normalizeType(String type) {
        String value = type == null ? "" : type.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("POST", "COMMENT", "USER", "DIRECT_MESSAGE", "ANONYMOUS_MESSAGE", "CONSULTATION_MESSAGE").contains(value))
            throw new BusinessException(ModerationErrorCode.REPORT_INVALID, "target type");
        return value;
    }

    private void writeAudit(Long actorId, Set<String> roles, String action, String type, long resourceId) {
        audit.writeWithBusinessTransaction(new AuditEvent(traceId(), TraceId.generate().value().substring(0, 16), actorId,
                roles.stream().sorted().map(r -> "\"" + r + "\"").collect(java.util.stream.Collectors.joining(",", "[", "]")),
                action, type, Long.toString(resourceId), AuditResult.SUCCESS, null, 0L, Instant.now()));
    }

    private String traceId() { return traceContext.currentTraceId().orElseGet(TraceId::generate).value(); }
    private static int rank(String risk) { return switch (risk) { case "CRISIS" -> 4; case "HIGH" -> 3; case "MEDIUM" -> 2; default -> 1; }; }
    private static String hash(String value) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); } catch (Exception e) { throw new IllegalStateException(e); } }

    private record Rule(long id, String pattern, String riskLevel, String action) { }
    private record CaseRow(long id, String resourceType, long resourceId, String riskLevel, String status) { }
    private record UnlockScope(String resourceType, long resourceId, String status) { }
    private record GrantRow(long id, long granteeId, String resourceType, long resourceId, Instant expiresAt, String status) { }
    public record ReportView(String id, String targetType, String targetId, String reasonCode, String status) { }
    public record CaseView(String id, String resourceType, String resourceId, String source, String riskLevel, String status, Long assignedTo, Instant createdAt) { }
    public record CaseDetail(CaseView item, String content) { }
    public record CrisisView(String id, String sourceType, String sourceId, String riskLevel, String status, String summary, Long ownerAdminId, Instant createdAt) { }
    public record UnlockRequestView(String id, long crisisEventId, long requesterId, String status, Instant expiresAt) { }
    public record IdentityView(String requestId, String resourceType, String resourceId, Long revealedUserId, String result) { }
}
