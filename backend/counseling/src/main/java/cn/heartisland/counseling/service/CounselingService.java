package cn.heartisland.counseling.service;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.crypto.envelope.Aad;
import cn.heartisland.common.crypto.envelope.EnvelopeCryptoService;
import cn.heartisland.common.file.entity.FilePurpose;
import cn.heartisland.common.file.service.StoredFileService;
import cn.heartisland.common.log.audit.AuditEvent;
import cn.heartisland.common.log.audit.AuditResult;
import cn.heartisland.common.log.audit.TransactionalAuditService;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.common.security.token.HeartIslandRoles;
import cn.heartisland.counseling.CounselingErrorCode;
import cn.heartisland.counseling.CounselingException;
import cn.heartisland.user.entity.UserAccount;
import cn.heartisland.user.repository.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.LongSupplier;

public class CounselingService {
    public static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    private static final int DEFAULT_GENERATION_DAYS = 60;
    private static final Set<String> APPOINTMENT_STATUSES = Set.of("PENDING", "ACCEPTED", "REJECTED", "CANCELLED", "IN_PROGRESS", "COMPLETED");

    private final JdbcTemplate jdbc;
    private final LongSupplier ids;
    private final EnvelopeCryptoService crypto;
    private final StoredFileService files;
    private final UserRepository users;
    private final TransactionalAuditService audit;
    private final TraceContextView traceContext;

    public CounselingService(JdbcTemplate jdbc, LongSupplier ids, EnvelopeCryptoService crypto,
                             StoredFileService files, UserRepository users,
                             TransactionalAuditService audit, TraceContextView traceContext) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.crypto = crypto;
        this.files = files;
        this.users = users;
        this.audit = audit;
        this.traceContext = traceContext;
    }

    @Transactional
    public ApplicationView submitApplication(AuthenticatedUser actor, String realName, String introduction,
                                              List<Long> credentialFileIds, List<String> expertiseCodes) {
        requireActiveUser(actor.userId());
        String name = requiredText(realName, 100, CounselingErrorCode.INVALID_REQUEST);
        String intro = requiredText(introduction, 2000, CounselingErrorCode.INVALID_REQUEST);
        List<Long> fileIds = validateCredentialFiles(actor.userId(), credentialFileIds);
        List<Long> expertiseIds = resolveExpertise(expertiseCodes);
        ApplicationRow active = activeApplication(actor.userId());
        if (active != null && "PENDING".equals(active.status())) {
            return applicationView(active.id());
        }
        if (active != null && "NEEDS_INFO".equals(active.status())) {
            byte[] ciphertext = encryptName(active.id(), name);
            updateApplication(active.id(), actor.userId(), ciphertext, intro);
            replaceApplicationExpertise(active.id(), expertiseIds);
            replaceCredentials(active.id(), fileIds);
            audit(actor, "COUNSELOR_APPLICATION_RESUBMITTED", active.id());
            return applicationView(active.id());
        }

        long applicationId = ids.getAsLong();
        byte[] ciphertext = encryptName(applicationId, name);
        Instant now = Instant.now();
        jdbc.update("UPDATE counselor_profile SET verification_status = 'PENDING', updated_at = ? WHERE user_id = ? AND verification_status = 'APPROVED'",
                now, actor.userId());
        try {
            jdbc.update("""
                    INSERT INTO counselor_application (id, applicant_id, real_name_ciphertext, key_version,
                        introduction, status, created_at, updated_at, created_trace_id, updated_trace_id)
                    VALUES (?, ?, ?, ?, ?, 'PENDING', ?, ?, ?, ?)
                    """, applicationId, actor.userId(), ciphertext, "envelope-v1", intro, now, now, traceId(), traceId());
            replaceApplicationExpertise(applicationId, expertiseIds);
            replaceCredentials(applicationId, fileIds);
        } catch (DataIntegrityViolationException duplicate) {
            ApplicationRow concurrent = activeApplication(actor.userId());
            if (concurrent != null) return applicationView(concurrent.id());
            throw new CounselingException(CounselingErrorCode.APPLICATION_CONFLICT, "concurrent application");
        }
        audit(actor, "COUNSELOR_APPLICATION_SUBMITTED", applicationId);
        return applicationView(applicationId);
    }

    public ApplicationView getApplication(long applicantId) {
        return jdbc.query("SELECT id FROM counselor_application WHERE applicant_id = ? ORDER BY created_at DESC, id DESC LIMIT 1",
                (rs, row) -> applicationView(rs.getLong(1)), applicantId).stream().findFirst()
                .orElseThrow(() -> new CounselingException(CounselingErrorCode.APPLICATION_NOT_FOUND, "application"));
    }

    @Transactional
    public ApplicationView reviewApplication(long applicationId, AuthenticatedUser reviewer, ReviewAction action,
                                              String reviewNote) {
        requireAdmin(reviewer);
        String note = requiredText(reviewNote, 1000, CounselingErrorCode.INVALID_REQUEST);
        ApplicationRow row = jdbc.query("SELECT id, applicant_id, status, introduction FROM counselor_application WHERE id = ? FOR UPDATE",
                (rs, n) -> new ApplicationRow(rs.getLong("id"), rs.getLong("applicant_id"),
                        rs.getString("status"), rs.getString("introduction")), applicationId).stream().findFirst()
                .orElseThrow(() -> new CounselingException(CounselingErrorCode.APPLICATION_NOT_FOUND, "application"));
        if (!Set.of("PENDING", "NEEDS_INFO").contains(row.status())) {
            throw new CounselingException(CounselingErrorCode.APPLICATION_CONFLICT, "application is finalized");
        }
        Instant now = Instant.now();
        jdbc.update("UPDATE counselor_application SET status = ?, reviewer_id = ?, review_note = ?, reviewed_at = ?, updated_at = ?, updated_trace_id = ? WHERE id = ? AND status IN ('PENDING','NEEDS_INFO')",
                action.status, reviewer.userId(), note, now, now, traceId(), applicationId);
        if (action == ReviewAction.APPROVE) {
            UserAccount applicant = requireActiveUser(row.applicantId());
            jdbc.update("""
                    INSERT INTO counselor_profile (user_id, display_name, introduction, verification_status, created_at, updated_at)
                    VALUES (?, ?, ?, 'APPROVED', ?, ?)
                    ON DUPLICATE KEY UPDATE display_name = VALUES(display_name), introduction = VALUES(introduction),
                        verification_status = 'APPROVED', updated_at = VALUES(updated_at)
                    """, row.applicantId(), applicant.nickname(), row.introduction(), now, now);
            jdbc.update("DELETE FROM counselor_expertise WHERE counselor_id = ?", row.applicantId());
            jdbc.update("INSERT INTO counselor_expertise (counselor_id, expertise_id, created_at) SELECT ?, expertise_id, ? FROM counselor_application_expertise WHERE application_id = ?",
                    row.applicantId(), now, applicationId);
            users.grantRoleIfAbsent(row.applicantId(), HeartIslandRoles.COUNSELOR, reviewer.userId());
        } else if (action == ReviewAction.REJECT) {
            jdbc.update("UPDATE counselor_profile SET verification_status = 'REJECTED', updated_at = ? WHERE user_id = ?",
                    now, row.applicantId());
        }
        audit(reviewer, "COUNSELOR_APPLICATION_" + action.name(), applicationId);
        return applicationView(applicationId);
    }

    public ProfileView profile(long counselorId) {
        return jdbc.query("SELECT user_id, display_name, introduction, verification_status, rating_avg, rating_count FROM counselor_profile WHERE user_id = ? AND verification_status = 'APPROVED'",
                (rs, row) -> profile(rs), counselorId).stream().findFirst()
                .orElseThrow(() -> new CounselingException(CounselingErrorCode.COUNSELOR_NOT_FOUND, "profile"));
    }

    public List<ProfileView> profiles(String specialty, int page, int size) {
        int boundedSize = Math.max(1, Math.min(size, 100));
        int boundedPage = Math.max(1, page);
        String code = specialty == null ? null : specialty.trim().toUpperCase(Locale.ROOT);
        String sql = """
                SELECT DISTINCT p.user_id, p.display_name, p.introduction, p.verification_status, p.rating_avg, p.rating_count
                  FROM counselor_profile p LEFT JOIN counselor_expertise ce ON ce.counselor_id = p.user_id
                  LEFT JOIN expertise e ON e.id = ce.expertise_id
                 WHERE p.verification_status = 'APPROVED' AND (? IS NULL OR e.code = ?)
                 ORDER BY p.user_id LIMIT ? OFFSET ?
                """;
        return jdbc.query(sql, (rs, row) -> profile(rs), code, code, boundedSize, (boundedPage - 1) * boundedSize);
    }

    @Transactional
    public ProfileView updateProfile(AuthenticatedUser actor, String introduction, List<String> expertiseCodes) {
        requireCounselor(actor);
        String intro = requiredText(introduction, 2000, CounselingErrorCode.INVALID_REQUEST);
        List<Long> expertiseIds = resolveExpertise(expertiseCodes);
        if (jdbc.update("UPDATE counselor_profile SET introduction = ?, updated_at = ? WHERE user_id = ? AND verification_status = 'APPROVED'",
                intro, Instant.now(), actor.userId()) != 1) {
            throw new CounselingException(CounselingErrorCode.COUNSELOR_NOT_FOUND, "approved profile");
        }
        jdbc.update("DELETE FROM counselor_expertise WHERE counselor_id = ?", actor.userId());
        for (Long expertiseId : expertiseIds) {
            jdbc.update("INSERT INTO counselor_expertise (counselor_id, expertise_id, created_at) VALUES (?, ?, ?)", actor.userId(), expertiseId, Instant.now());
        }
        audit(actor, "COUNSELOR_PROFILE_UPDATED", actor.userId());
        return profile(actor.userId());
    }

    @Transactional
    public RuleView addRule(AuthenticatedUser actor, int weekday, LocalTime start, LocalTime end,
                            LocalDate effectiveFrom, LocalDate effectiveTo) {
        requireCounselor(actor);
        validateRange(weekday, start, end);
        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        if (effectiveFrom == null || effectiveFrom.isBefore(today) || effectiveTo != null && effectiveTo.isBefore(effectiveFrom)) {
            throw new CounselingException(CounselingErrorCode.INVALID_REQUEST, "rule effective dates");
        }
        long id = ids.getAsLong();
        Instant now = Instant.now();
        jdbc.update("INSERT INTO counselor_schedule_rule (id, counselor_id, weekday, start_time, end_time, timezone, effective_from, effective_to, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, actor.userId(), weekday, Time.valueOf(start), Time.valueOf(end), BUSINESS_ZONE.getId(), Date.valueOf(effectiveFrom), effectiveTo == null ? null : Date.valueOf(effectiveTo), now, now);
        audit(actor, "COUNSELOR_SCHEDULE_RULE_CREATED", id);
        generateSlots(effectiveFrom, DEFAULT_GENERATION_DAYS);
        return rule(id);
    }

    @Transactional
    public RuleView updateRule(AuthenticatedUser actor, long ruleId, LocalTime start, LocalTime end,
                               LocalDate effectiveTo, boolean enabled) {
        requireCounselor(actor);
        validateRange(1, start, end);
        if (jdbc.update("UPDATE counselor_schedule_rule SET start_time = ?, end_time = ?, effective_to = ?, enabled = ?, updated_at = ? WHERE id = ? AND counselor_id = ? AND effective_from > ?",
                Time.valueOf(start), Time.valueOf(end), effectiveTo == null ? null : Date.valueOf(effectiveTo), enabled, Instant.now(), ruleId, actor.userId(), Date.valueOf(LocalDate.now(BUSINESS_ZONE))) != 1) {
            throw new CounselingException(CounselingErrorCode.SCHEDULE_CONFLICT, "rule has started or is not owned");
        }
        audit(actor, "COUNSELOR_SCHEDULE_RULE_UPDATED", ruleId);
        return rule(ruleId);
    }

    @Transactional
    public OverrideView addOverride(AuthenticatedUser actor, LocalDate slotDate, LocalTime start, LocalTime end,
                                    OverrideAction action) {
        requireCounselor(actor);
        validateRange(1, start, end);
        if (slotDate == null || slotDate.isBefore(LocalDate.now(BUSINESS_ZONE))) {
            throw new CounselingException(CounselingErrorCode.INVALID_REQUEST, "override date");
        }
        long id = ids.getAsLong();
        try {
            jdbc.update("INSERT INTO counselor_schedule_override (id, counselor_id, slot_date, start_time, end_time, action, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    id, actor.userId(), Date.valueOf(slotDate), Time.valueOf(start), Time.valueOf(end), action.name(), Instant.now());
        } catch (DataIntegrityViolationException duplicate) {
            return overrideFor(actor.userId(), slotDate, start, end, action);
        }
        generateSlots(slotDate, 1);
        audit(actor, "COUNSELOR_SCHEDULE_OVERRIDE_CREATED", id);
        return overrideFor(actor.userId(), slotDate, start, end, action);
    }

    public List<SlotView> slots(long counselorId, LocalDate from, LocalDate to) {
        profile(counselorId);
        LocalDate start = from == null ? LocalDate.now(BUSINESS_ZONE) : from;
        LocalDate end = to == null ? start.plusDays(7) : to;
        if (start.isBefore(LocalDate.now(BUSINESS_ZONE)) || end.isBefore(start) || end.isAfter(start.plusDays(60))) {
            throw new CounselingException(CounselingErrorCode.INVALID_REQUEST, "slot date range");
        }
        return jdbc.query("SELECT id, counselor_id, slot_date, start_time, end_time, start_at_utc, end_at_utc, status, source_type FROM counselor_slot WHERE counselor_id = ? AND slot_date BETWEEN ? AND ? AND status = 'AVAILABLE' ORDER BY slot_date, start_time",
                (rs, row) -> new SlotView(Long.toString(rs.getLong("id")), Long.toString(rs.getLong("counselor_id")),
                        rs.getDate("slot_date").toLocalDate(), rs.getTime("start_time").toLocalTime(), rs.getTime("end_time").toLocalTime(),
                        rs.getTimestamp("start_at_utc").toInstant(), rs.getTimestamp("end_at_utc").toInstant(), rs.getString("status"), rs.getString("source_type")),
                counselorId, Date.valueOf(start), Date.valueOf(end));
    }

    @Transactional(noRollbackFor = DuplicateKeyException.class)
    public AppointmentView submitAppointment(AuthenticatedUser actor, long counselorId, long slotId,
                                             String requestNote, String idempotencyKey) {
        requireActiveUser(actor.userId());
        String key = requiredIdempotencyKey(idempotencyKey);
        String note = optionalText(requestNote, 1000);
        var existing = jdbc.query("SELECT id, counselor_id, slot_id FROM appointment WHERE user_id = ? AND idempotency_key = ?",
                (rs, row) -> new ExistingAppointment(rs.getLong(1), rs.getLong(2), rs.getLong(3)), actor.userId(), key)
                .stream().findFirst();
        if (existing.isPresent()) {
            if (existing.get().counselorId() != counselorId || existing.get().slotId() != slotId) {
                throw new CounselingException(CounselingErrorCode.APPOINTMENT_CONFLICT, "idempotency key reused");
            }
            return appointmentView(existing.get().id(), actor.userId());
        }

        SlotRow slot = lockSlot(slotId);
        Instant now = Instant.now();
        if (slot.counselorId() != counselorId || !"AVAILABLE".equals(slot.status()) || !slot.startAt().isAfter(now)) {
            throw new CounselingException(CounselingErrorCode.APPOINTMENT_CONFLICT, "slot unavailable");
        }
        long appointmentId = ids.getAsLong();
        try {
            jdbc.update("""
                    INSERT INTO appointment (id, slot_id, user_id, counselor_id, status, request_note,
                        idempotency_key, created_at, updated_at, created_trace_id, updated_trace_id)
                    VALUES (?, ?, ?, ?, 'PENDING', ?, ?, ?, ?, ?, ?)
                    """, appointmentId, slotId, actor.userId(), counselorId, note, key, now, now, traceId(), traceId());
        } catch (DuplicateKeyException duplicate) {
            var concurrent = jdbc.query("SELECT id, counselor_id, slot_id FROM appointment WHERE user_id = ? AND idempotency_key = ?",
                    (rs, row) -> new ExistingAppointment(rs.getLong(1), rs.getLong(2), rs.getLong(3)), actor.userId(), key)
                    .stream().findFirst();
            if (concurrent.isPresent() && concurrent.get().counselorId() == counselorId && concurrent.get().slotId() == slotId) {
                return appointmentView(concurrent.get().id(), actor.userId());
            }
            throw new CounselingException(CounselingErrorCode.APPOINTMENT_CONFLICT, "duplicate appointment");
        }
        if (jdbc.update("UPDATE counselor_slot SET status = 'LOCKED', active_appointment_id = ?, updated_at = ? WHERE id = ? AND status = 'AVAILABLE'",
                appointmentId, now, slotId) != 1) {
            throw new CounselingException(CounselingErrorCode.APPOINTMENT_CONFLICT, "slot changed");
        }
        audit(actor, "APPOINTMENT_SUBMITTED", appointmentId);
        return appointmentView(appointmentId, actor.userId());
    }

    public List<AppointmentView> appointments(AuthenticatedUser actor, String status, int page, int size) {
        String requested = status == null || status.isBlank() ? null : status.trim().toUpperCase(Locale.ROOT);
        if (requested != null && !APPOINTMENT_STATUSES.contains(requested)) {
            throw new CounselingException(CounselingErrorCode.INVALID_REQUEST, "appointment status");
        }
        int boundedSize = Math.max(1, Math.min(size, 100));
        int boundedPage = Math.max(1, page);
        return jdbc.query("""
                SELECT a.id, a.slot_id, a.user_id, a.counselor_id, a.status, a.request_note, a.decision_note,
                       a.accepted_at, a.cancelled_at, a.started_at, a.completed_at, a.created_at, a.updated_at,
                       s.start_at_utc, s.end_at_utc
                  FROM appointment a JOIN counselor_slot s ON s.id = a.slot_id
                 WHERE (a.user_id = ? OR a.counselor_id = ?) AND (? IS NULL OR a.status = ?)
                 ORDER BY a.created_at DESC, a.id DESC LIMIT ? OFFSET ?
                """, (rs, row) -> appointment(rs), actor.userId(), actor.userId(), requested, requested,
                boundedSize, (boundedPage - 1) * boundedSize);
    }

    public AppointmentView appointment(long appointmentId, AuthenticatedUser actor) {
        return appointmentView(appointmentId, actor.userId());
    }

    @Transactional
    public AppointmentView acceptAppointment(long appointmentId, AuthenticatedUser actor, String decisionNote) {
        AppointmentRow current = appointmentIdentity(appointmentId);
        requireCounselor(actor);
        if (current.counselorId() != actor.userId()) throw new CounselingException(CounselingErrorCode.ACCESS_DENIED, "appointment counselor");
        lockSlot(current.slotId());
        AppointmentRow row = lockAppointment(appointmentId);
        if (!"PENDING".equals(row.status())) throw new CounselingException(CounselingErrorCode.APPOINTMENT_CONFLICT, "appointment finalized");
        Instant now = Instant.now();
        jdbc.update("UPDATE appointment SET status = 'ACCEPTED', decision_note = ?, accepted_at = ?, updated_at = ?, updated_trace_id = ? WHERE id = ? AND status = 'PENDING'",
                optionalText(decisionNote, 1000), now, now, traceId(), appointmentId);
        audit(actor, "APPOINTMENT_ACCEPTED", appointmentId);
        return appointmentView(appointmentId, actor.userId());
    }

    @Transactional
    public AppointmentView rejectAppointment(long appointmentId, AuthenticatedUser actor, String decisionNote) {
        AppointmentRow current = appointmentIdentity(appointmentId);
        requireCounselor(actor);
        if (current.counselorId() != actor.userId()) throw new CounselingException(CounselingErrorCode.ACCESS_DENIED, "appointment counselor");
        lockSlot(current.slotId());
        AppointmentRow row = lockAppointment(appointmentId);
        if (!"PENDING".equals(row.status())) throw new CounselingException(CounselingErrorCode.APPOINTMENT_CONFLICT, "appointment finalized");
        Instant now = Instant.now();
        jdbc.update("UPDATE appointment SET status = 'REJECTED', decision_note = ?, updated_at = ?, updated_trace_id = ? WHERE id = ? AND status = 'PENDING'",
                optionalText(decisionNote, 1000), now, traceId(), appointmentId);
        releaseSlot(appointmentId, now);
        audit(actor, "APPOINTMENT_REJECTED", appointmentId);
        return appointmentView(appointmentId, actor.userId());
    }

    @Transactional
    public AppointmentView cancelAppointment(long appointmentId, AuthenticatedUser actor) {
        AppointmentRow current = appointmentIdentity(appointmentId);
        boolean client = current.userId() == actor.userId();
        if (!client && current.counselorId() != actor.userId()) {
            throw new CounselingException(CounselingErrorCode.ACCESS_DENIED, "appointment participant");
        }
        if (!client) requireCounselor(actor);
        lockSlot(current.slotId());
        AppointmentRow row = lockAppointment(appointmentId);
        if (!Set.of("PENDING", "ACCEPTED").contains(row.status())) {
            throw new CounselingException(CounselingErrorCode.APPOINTMENT_CONFLICT, "appointment cannot cancel");
        }
        Instant now = Instant.now();
        if (client && !row.startAt().isAfter(now.plus(Duration.ofHours(24)))) {
            throw new CounselingException(CounselingErrorCode.APPOINTMENT_CONFLICT, "cancellation window");
        }
        jdbc.update("UPDATE appointment SET status = 'CANCELLED', cancelled_at = ?, updated_at = ?, updated_trace_id = ? WHERE id = ? AND status IN ('PENDING','ACCEPTED')",
                now, now, traceId(), appointmentId);
        releaseSlot(appointmentId, now);
        audit(actor, "APPOINTMENT_CANCELLED", appointmentId);
        return appointmentView(appointmentId, actor.userId());
    }

    public int generateSlots(LocalDate from, int days) {
        LocalDate first = from == null ? LocalDate.now(BUSINESS_ZONE) : from;
        int count = 0;
        List<Long> counselors = jdbc.queryForList("SELECT user_id FROM counselor_profile WHERE verification_status = 'APPROVED' ORDER BY user_id", Long.class);
        for (Long counselorId : counselors) {
            for (int offset = 0; offset < Math.max(1, Math.min(days, DEFAULT_GENERATION_DAYS)); offset++) {
                count += generateForDate(counselorId, first.plusDays(offset));
            }
        }
        return count;
    }

    private int generateForDate(long counselorId, LocalDate date) {
        List<Range> base = jdbc.query("SELECT start_time, end_time FROM counselor_schedule_rule WHERE counselor_id = ? AND weekday = ? AND enabled = 1 AND effective_from <= ? AND (effective_to IS NULL OR effective_to >= ?)",
                (rs, row) -> new Range(rs.getTime(1).toLocalTime(), rs.getTime(2).toLocalTime()), counselorId, date.getDayOfWeek().getValue(), Date.valueOf(date), Date.valueOf(date));
        List<OverrideRow> overrides = jdbc.query("SELECT start_time, end_time, action FROM counselor_schedule_override WHERE counselor_id = ? AND slot_date = ? ORDER BY id",
                (rs, row) -> new OverrideRow(rs.getTime(1).toLocalTime(), rs.getTime(2).toLocalTime(), OverrideAction.valueOf(rs.getString(3))), counselorId, Date.valueOf(date));
        List<Range> desired = applyOverrides(base, overrides);
        int processed = 0;
        for (Range range : desired) {
            for (LocalTime start = range.start(); start.isBefore(range.end()); start = start.plusMinutes(30)) {
                LocalTime end = start.plusMinutes(30);
                if (end.isAfter(range.end())) break;
                LocalDateTime startLocal = LocalDateTime.of(date, start);
                LocalDateTime endLocal = LocalDateTime.of(date, end);
                Instant startUtc = startLocal.atZone(BUSINESS_ZONE).toInstant();
                Instant endUtc = endLocal.atZone(BUSINESS_ZONE).toInstant();
                int inserted = jdbc.update("INSERT IGNORE INTO counselor_slot (id, counselor_id, slot_date, start_time, end_time, start_at_utc, end_at_utc, status, source_type, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, 'AVAILABLE', 'RULE', ?, ?)",
                        ids.getAsLong(), counselorId, Date.valueOf(date), Time.valueOf(start), Time.valueOf(end), Timestamp.from(startUtc), Timestamp.from(endUtc), Instant.now(), Instant.now());
                if (inserted == 1) processed++;
                jdbc.update("UPDATE counselor_slot SET status = 'AVAILABLE', updated_at = ? WHERE counselor_id = ? AND slot_date = ? AND start_time = ? AND status = 'CLOSED' AND active_appointment_id IS NULL",
                        Instant.now(), counselorId, Date.valueOf(date), Time.valueOf(start));
            }
        }
        closeUnwantedAvailableSlots(counselorId, date, desired);
        return processed;
    }

    private AppointmentView appointmentView(long appointmentId, long actorId) {
        var visible = jdbc.query("""
                SELECT a.id, a.slot_id, a.user_id, a.counselor_id, a.status, a.request_note, a.decision_note,
                       a.accepted_at, a.cancelled_at, a.started_at, a.completed_at, a.created_at, a.updated_at,
                       s.start_at_utc, s.end_at_utc
                  FROM appointment a JOIN counselor_slot s ON s.id = a.slot_id
                 WHERE a.id = ? AND (a.user_id = ? OR a.counselor_id = ?)
                """, (rs, row) -> appointment(rs), appointmentId, actorId, actorId);
        if (!visible.isEmpty()) return visible.getFirst();
        if (jdbc.queryForObject("SELECT COUNT(*) FROM appointment WHERE id = ?", Integer.class, appointmentId) == 1) {
            throw new CounselingException(CounselingErrorCode.ACCESS_DENIED, "appointment participant");
        }
        throw new CounselingException(CounselingErrorCode.APPOINTMENT_NOT_FOUND, "appointment");
    }

    private AppointmentRow appointmentIdentity(long appointmentId) {
        return jdbc.query("SELECT a.id, a.slot_id, a.user_id, a.counselor_id, a.status, a.request_note, a.decision_note, a.accepted_at, a.cancelled_at, a.started_at, a.completed_at, a.created_at, a.updated_at, s.start_at_utc, s.end_at_utc FROM appointment a JOIN counselor_slot s ON s.id = a.slot_id WHERE a.id = ?",
                (rs, row) -> appointmentRow(rs), appointmentId).stream().findFirst()
                .orElseThrow(() -> new CounselingException(CounselingErrorCode.APPOINTMENT_NOT_FOUND, "appointment"));
    }

    private AppointmentRow lockAppointment(long appointmentId) {
        return jdbc.query("SELECT a.id, a.slot_id, a.user_id, a.counselor_id, a.status, a.request_note, a.decision_note, a.accepted_at, a.cancelled_at, a.started_at, a.completed_at, a.created_at, a.updated_at, s.start_at_utc, s.end_at_utc FROM appointment a JOIN counselor_slot s ON s.id = a.slot_id WHERE a.id = ? FOR UPDATE",
                (rs, row) -> appointmentRow(rs), appointmentId).stream().findFirst()
                .orElseThrow(() -> new CounselingException(CounselingErrorCode.APPOINTMENT_NOT_FOUND, "appointment"));
    }

    private SlotRow lockSlot(long slotId) {
        return jdbc.query("SELECT id, counselor_id, status, active_appointment_id, start_at_utc, end_at_utc FROM counselor_slot WHERE id = ? FOR UPDATE",
                (rs, row) -> new SlotRow(rs.getLong("id"), rs.getLong("counselor_id"), rs.getString("status"),
                        rs.getObject("active_appointment_id", Long.class), rs.getTimestamp("start_at_utc").toInstant(),
                        rs.getTimestamp("end_at_utc").toInstant()), slotId).stream().findFirst()
                .orElseThrow(() -> new CounselingException(CounselingErrorCode.SLOT_NOT_FOUND, "slot"));
    }

    private void releaseSlot(long appointmentId, Instant now) {
        jdbc.update("UPDATE counselor_slot SET status = 'AVAILABLE', active_appointment_id = NULL, updated_at = ? WHERE active_appointment_id = ? AND status = 'LOCKED'",
                now, appointmentId);
    }

    private void closeUnwantedAvailableSlots(long counselorId, LocalDate date, List<Range> desired) {
        List<Long> slotIds = jdbc.queryForList("SELECT id FROM counselor_slot WHERE counselor_id = ? AND slot_date = ? AND status = 'AVAILABLE'", Long.class, counselorId, Date.valueOf(date));
        for (Long slotId : slotIds) {
            LocalTime start = jdbc.queryForObject("SELECT start_time FROM counselor_slot WHERE id = ?", LocalTime.class, slotId);
            if (desired.stream().noneMatch(range -> !start.isBefore(range.start()) && start.isBefore(range.end()))) {
                jdbc.update("UPDATE counselor_slot SET status = 'CLOSED', updated_at = ? WHERE id = ? AND status = 'AVAILABLE'", Instant.now(), slotId);
            }
        }
    }

    private static List<Range> applyOverrides(List<Range> base, List<OverrideRow> overrides) {
        List<Range> result = new ArrayList<>(base);
        boolean replace = overrides.stream().anyMatch(o -> o.action() == OverrideAction.REPLACE);
        if (replace) result.clear();
        for (OverrideRow override : overrides) {
            if (override.action() == OverrideAction.CLOSE) {
                Range cut = new Range(override.start(), override.end());
                List<Range> remaining = new ArrayList<>();
                for (Range range : result) remaining.addAll(subtract(range, cut));
                result = remaining;
            }
        }
        for (OverrideRow override : overrides) {
            if (override.action() == OverrideAction.ADD || override.action() == OverrideAction.REPLACE) {
                result.add(new Range(override.start(), override.end()));
            }
        }
        return merge(result);
    }

    private static List<Range> subtract(Range source, Range cut) {
        if (!overlaps(source, cut)) return List.of(source);
        List<Range> result = new ArrayList<>();
        if (source.start().isBefore(cut.start())) result.add(new Range(source.start(), cut.start()));
        if (cut.end().isBefore(source.end())) result.add(new Range(cut.end(), source.end()));
        return result;
    }

    private static List<Range> merge(List<Range> ranges) {
        List<Range> sorted = ranges.stream().sorted(java.util.Comparator.comparing(Range::start)).toList();
        List<Range> merged = new ArrayList<>();
        for (Range current : sorted) {
            if (merged.isEmpty() || current.start().isAfter(merged.getLast().end())) merged.add(current);
            else if (current.end().isAfter(merged.getLast().end())) merged.set(merged.size() - 1, new Range(merged.getLast().start(), current.end()));
        }
        return merged;
    }

    private static boolean overlaps(Range a, Range b) {
        return a.start().isBefore(b.end()) && b.start().isBefore(a.end());
    }

    private ApplicationRow activeApplication(long applicantId) {
        return jdbc.query("SELECT id, applicant_id, status, introduction FROM counselor_application WHERE applicant_id = ? AND status IN ('PENDING','NEEDS_INFO') ORDER BY id DESC LIMIT 1",
                (rs, row) -> new ApplicationRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4)), applicantId).stream().findFirst().orElse(null);
    }

    private ApplicationView applicationView(long applicationId) {
        ApplicationDetails row = jdbc.query("SELECT id, applicant_id, status, introduction, created_at, reviewed_at, review_note FROM counselor_application WHERE id = ?",
                (rs, n) -> new ApplicationDetails(rs.getLong("id"), rs.getLong("applicant_id"), rs.getString("status"), rs.getString("introduction"), rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("reviewed_at"), rs.getString("review_note")), applicationId).stream().findFirst()
                .orElseThrow(() -> new CounselingException(CounselingErrorCode.APPLICATION_NOT_FOUND, "application"));
        List<String> files = jdbc.queryForList("SELECT CAST(file_id AS CHAR) FROM counselor_credential WHERE application_id = ? ORDER BY file_id", String.class, applicationId);
        List<String> expertise = jdbc.queryForList("SELECT e.code FROM counselor_application_expertise ae JOIN expertise e ON e.id = ae.expertise_id WHERE ae.application_id = ? ORDER BY e.code", String.class, applicationId);
        return new ApplicationView(Long.toString(row.id()), row.status(), row.introduction(), files, expertise, row.createdAt(), row.reviewedAt() == null ? null : row.reviewedAt().toInstant(), row.reviewNote());
    }

    private ProfileView profile(java.sql.ResultSet rs) throws java.sql.SQLException {
        long id = rs.getLong("user_id");
        List<String> expertise = jdbc.queryForList("SELECT e.code FROM counselor_expertise ce JOIN expertise e ON e.id = ce.expertise_id WHERE ce.counselor_id = ? ORDER BY e.code", String.class, id);
        return new ProfileView(Long.toString(id), rs.getString("display_name"), rs.getString("introduction"), rs.getString("verification_status"), rs.getBigDecimal("rating_avg"), rs.getInt("rating_count"), expertise);
    }

    private RuleView rule(long id) {
        return jdbc.query("SELECT id, counselor_id, weekday, start_time, end_time, timezone, effective_from, effective_to, enabled FROM counselor_schedule_rule WHERE id = ?",
                (rs, n) -> new RuleView(Long.toString(rs.getLong(1)), Long.toString(rs.getLong(2)), rs.getInt(3), rs.getTime(4).toLocalTime(), rs.getTime(5).toLocalTime(), rs.getString(6), rs.getDate(7).toLocalDate(), rs.getDate(8) == null ? null : rs.getDate(8).toLocalDate(), rs.getBoolean(9)), id).stream().findFirst()
                .orElseThrow(() -> new CounselingException(CounselingErrorCode.RULE_NOT_FOUND, "rule"));
    }

    private OverrideView overrideFor(long counselorId, LocalDate date, LocalTime start, LocalTime end, OverrideAction action) {
        return jdbc.query("SELECT id, counselor_id, slot_date, start_time, end_time, action FROM counselor_schedule_override WHERE counselor_id = ? AND slot_date = ? AND start_time = ? AND end_time = ? AND action = ?",
                (rs, n) -> new OverrideView(Long.toString(rs.getLong(1)), Long.toString(rs.getLong(2)), rs.getDate(3).toLocalDate(), rs.getTime(4).toLocalTime(), rs.getTime(5).toLocalTime(), rs.getString(6)), counselorId, Date.valueOf(date), Time.valueOf(start), Time.valueOf(end), action.name()).stream().findFirst()
                .orElseThrow(() -> new CounselingException(CounselingErrorCode.SCHEDULE_CONFLICT, "override"));
    }

    private List<Long> validateCredentialFiles(long ownerId, List<Long> fileIds) {
        if (fileIds == null || fileIds.isEmpty() || fileIds.size() > 10 || new LinkedHashSet<>(fileIds).size() != fileIds.size()) {
            throw new CounselingException(CounselingErrorCode.INVALID_REQUEST, "credential files");
        }
        for (Long fileId : fileIds) {
            if (fileId == null || fileId <= 0) throw new CounselingException(CounselingErrorCode.INVALID_REQUEST, "credential file id");
            files.requireOwnedActive(fileId, ownerId, FilePurpose.COUNSELOR_CREDENTIAL);
        }
        return List.copyOf(fileIds);
    }

    private List<Long> resolveExpertise(List<String> codes) {
        if (codes == null || codes.isEmpty() || codes.size() > 8) throw new CounselingException(CounselingErrorCode.INVALID_REQUEST, "expertise");
        Set<String> normalized = new LinkedHashSet<>();
        for (String code : codes) {
            if (code == null || code.isBlank() || code.trim().length() > 40) throw new CounselingException(CounselingErrorCode.INVALID_REQUEST, "expertise code");
            normalized.add(code.trim().toUpperCase(Locale.ROOT));
        }
        List<Long> ids = jdbc.queryForList("SELECT id FROM expertise WHERE enabled = 1 AND code IN (" + "?,".repeat(normalized.size()).replaceAll(",$", "") + ") ORDER BY code", Long.class, normalized.toArray());
        if (ids.size() != normalized.size()) throw new CounselingException(CounselingErrorCode.INVALID_REQUEST, "unknown expertise");
        return ids;
    }

    private void replaceCredentials(long applicationId, List<Long> fileIds) {
        jdbc.update("DELETE FROM counselor_credential WHERE application_id = ?", applicationId);
        for (Long fileId : fileIds) jdbc.update("INSERT INTO counselor_credential (application_id, file_id, credential_type, created_at) VALUES (?, ?, 'GENERAL', ?)", applicationId, fileId, Instant.now());
    }

    private void replaceApplicationExpertise(long applicationId, List<Long> expertiseIds) {
        jdbc.update("DELETE FROM counselor_application_expertise WHERE application_id = ?", applicationId);
        for (Long expertiseId : expertiseIds) jdbc.update("INSERT INTO counselor_application_expertise (application_id, expertise_id, created_at) VALUES (?, ?, ?)", applicationId, expertiseId, Instant.now());
    }

    private void updateApplication(long applicationId, long applicantId, byte[] ciphertext, String introduction) {
        if (jdbc.update("UPDATE counselor_application SET real_name_ciphertext = ?, key_version = 'envelope-v1', introduction = ?, status = 'PENDING', updated_at = ?, updated_trace_id = ? WHERE id = ? AND applicant_id = ? AND status = 'NEEDS_INFO'",
                ciphertext, introduction, Instant.now(), traceId(), applicationId, applicantId) != 1) {
            throw new CounselingException(CounselingErrorCode.APPLICATION_CONFLICT, "application changed");
        }
    }

    private byte[] encryptName(long applicationId, String realName) {
        return crypto.packEnvelope(crypto.encrypt(realName.getBytes(StandardCharsets.UTF_8),
                new Aad("counselor-application", applicationId, "real-name")));
    }

    private UserAccount requireActiveUser(long userId) {
        UserAccount user = users.findById(userId).orElseThrow(() -> new CounselingException(CounselingErrorCode.ACCESS_DENIED, "user"));
        if (!user.enabled()) throw new CounselingException(CounselingErrorCode.ACCESS_DENIED, "disabled user");
        return user;
    }

    private void requireCounselor(AuthenticatedUser actor) {
        if (actor == null || !actor.roles().contains(HeartIslandRoles.COUNSELOR)) throw new CounselingException(CounselingErrorCode.ACCESS_DENIED, "counselor role");
        profile(actor.userId());
    }

    private void requireAdmin(AuthenticatedUser actor) {
        if (actor == null || !(actor.roles().contains(HeartIslandRoles.ADMIN) || actor.roles().contains(HeartIslandRoles.SUPER_ADMIN))) {
            throw new CounselingException(CounselingErrorCode.ACCESS_DENIED, "reviewer role");
        }
    }

    private static String requiredText(String value, int max, CounselingErrorCode code) {
        if (value == null || value.isBlank() || value.trim().length() > max) throw new CounselingException(code, "text length");
        return value.trim();
    }

    private static String optionalText(String value, int max) {
        if (value == null || value.isBlank()) return null;
        if (value.trim().length() > max) throw new CounselingException(CounselingErrorCode.INVALID_REQUEST, "text length");
        return value.trim();
    }

    private static String requiredIdempotencyKey(String value) {
        if (value == null || value.isBlank() || value.trim().length() > 100) {
            throw new CounselingException(CounselingErrorCode.INVALID_REQUEST, "idempotency key");
        }
        return value.trim();
    }

    private static void validateRange(int weekday, LocalTime start, LocalTime end) {
        if (weekday < 1 || weekday > 7 || start == null || end == null || !start.isBefore(end)
                || start.getSecond() != 0 || end.getSecond() != 0 || start.getNano() != 0 || end.getNano() != 0
                || start.getMinute() % 30 != 0 || end.getMinute() % 30 != 0) {
            throw new CounselingException(CounselingErrorCode.INVALID_REQUEST, "30 minute schedule range");
        }
    }

    private String traceId() { return traceContext.currentTraceId().orElseGet(TraceId::generate).value(); }

    private void audit(AuthenticatedUser actor, String action, long resourceId) {
        String roles = actor.roles().stream().sorted().map(role -> "\"" + role + "\"").collect(java.util.stream.Collectors.joining(",", "[", "]"));
        audit.writeWithBusinessTransaction(new AuditEvent(traceId(), TraceId.generate().value().substring(0, 16), actor.userId(), roles,
                action, "COUNSELING", Long.toString(resourceId), AuditResult.SUCCESS, null, 0L, Instant.now()));
    }

    private static AppointmentView appointment(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new AppointmentView(Long.toString(rs.getLong("id")), Long.toString(rs.getLong("slot_id")),
                Long.toString(rs.getLong("user_id")), Long.toString(rs.getLong("counselor_id")), rs.getString("status"),
                rs.getString("request_note"), rs.getString("decision_note"), rs.getTimestamp("start_at_utc").toInstant(),
                rs.getTimestamp("end_at_utc").toInstant(), instant(rs, "accepted_at"), instant(rs, "cancelled_at"),
                instant(rs, "started_at"), instant(rs, "completed_at"), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private static AppointmentRow appointmentRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new AppointmentRow(rs.getLong("id"), rs.getLong("slot_id"), rs.getLong("user_id"), rs.getLong("counselor_id"),
                rs.getString("status"), rs.getString("request_note"), rs.getString("decision_note"), instant(rs, "accepted_at"),
                instant(rs, "cancelled_at"), instant(rs, "started_at"), instant(rs, "completed_at"), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(), instant(rs, "start_at_utc"), instant(rs, "end_at_utc"));
    }

    private static Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        java.sql.Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    public enum ReviewAction { APPROVE("APPROVED"), REJECT("REJECTED"), NEEDS_INFO("NEEDS_INFO");
        private final String status;
        ReviewAction(String status) { this.status = status; }
    }
    public enum OverrideAction { ADD, CLOSE, REPLACE }
    private record ApplicationRow(long id, long applicantId, String status, String introduction) { }
    private record ApplicationDetails(long id, long applicantId, String status, String introduction,
                                      Instant createdAt, Timestamp reviewedAt, String reviewNote) { }
    private record Range(LocalTime start, LocalTime end) { }
    private record OverrideRow(LocalTime start, LocalTime end, OverrideAction action) { }
    private record ExistingAppointment(long id, long counselorId, long slotId) { }
    private record SlotRow(long id, long counselorId, String status, Long activeAppointmentId, Instant startAt, Instant endAt) { }
    private record AppointmentRow(long id, long slotId, long userId, long counselorId, String status,
                                  String requestNote, String decisionNote, Instant acceptedAt, Instant cancelledAt,
                                  Instant startedAt, Instant completedAt, Instant createdAt, Instant updatedAt,
                                  Instant startAt, Instant endAt) { }
    public record ApplicationView(String id, String status, String introduction, List<String> credentialFileIds,
                                  List<String> expertiseCodes, Instant createdAt, Instant reviewedAt, String reviewNote) { }
    public record ProfileView(String id, String displayName, String introduction, String verificationStatus,
                              java.math.BigDecimal ratingAvg, int ratingCount, List<String> expertiseCodes) { }
    public record RuleView(String id, String counselorId, int weekday, LocalTime startTime, LocalTime endTime,
                           String timezone, LocalDate effectiveFrom, LocalDate effectiveTo, boolean enabled) { }
    public record OverrideView(String id, String counselorId, LocalDate slotDate, LocalTime startTime, LocalTime endTime,
                               String action) { }
    public record SlotView(String id, String counselorId, LocalDate slotDate, LocalTime startTime, LocalTime endTime,
                           Instant startAtUtc, Instant endAtUtc, String status, String sourceType) { }
    public record AppointmentView(String id, String slotId, String userId, String counselorId, String status,
                                  String requestNote, String decisionNote, Instant startAt, Instant endAt,
                                  Instant acceptedAt, Instant cancelledAt, Instant startedAt, Instant completedAt,
                                  Instant createdAt, Instant updatedAt) { }
}
