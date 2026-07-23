package cn.heartisland.counseling.service;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.crypto.envelope.Aad;
import cn.heartisland.common.crypto.envelope.EnvelopeCryptoService;
import cn.heartisland.common.log.audit.AuditEvent;
import cn.heartisland.common.log.audit.AuditResult;
import cn.heartisland.common.log.audit.TransactionalAuditService;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.common.security.token.HeartIslandRoles;
import cn.heartisland.counseling.CounselingErrorCode;
import cn.heartisland.counseling.CounselingException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

public class ConsultationService {
    private static final int NONCE_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final Duration START_GRACE = Duration.ofHours(2);

    private final JdbcTemplate jdbc;
    private final LongSupplier ids;
    private final EnvelopeCryptoService crypto;
    private final TransactionalAuditService audit;
    private final TraceContextView traceContext;
    private final SecureRandom random = new SecureRandom();

    public ConsultationService(JdbcTemplate jdbc, LongSupplier ids, EnvelopeCryptoService crypto,
                               TransactionalAuditService audit, TraceContextView traceContext) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.crypto = crypto;
        this.audit = audit;
        this.traceContext = traceContext;
    }

    @Transactional
    public SessionView start(long appointmentId, AuthenticatedUser actor) {
        AppointmentRow appointment = lockAppointment(appointmentId);
        requireParticipant(appointment, actor);
        if (!"ACCEPTED".equals(appointment.status())) {
            throw new CounselingException(CounselingErrorCode.CONSULTATION_CONFLICT, "appointment is not accepted");
        }
        Instant now = Instant.now();
        if (now.isBefore(appointment.startAt()) || now.isAfter(appointment.endAt().plus(START_GRACE))) {
            throw new CounselingException(CounselingErrorCode.CONSULTATION_CONFLICT, "outside consultation window");
        }
        var existing = findSession(appointmentId);
        if (existing.isPresent()) {
            if ("ACTIVE".equals(existing.get().status())) return sessionView(existing.get());
            throw new CounselingException(CounselingErrorCode.CONSULTATION_CONFLICT, "session finalized");
        }
        long sessionId = ids.getAsLong();
        byte[] dataKey = new byte[32];
        random.nextBytes(dataKey);
        try {
            byte[] wrapped = crypto.packEnvelope(crypto.encrypt(dataKey,
                    new Aad("consultation-session", sessionId, "data-key")));
            jdbc.update("""
                    INSERT INTO consultation_session (id, appointment_id, status, wrapped_data_key, key_version,
                        next_seq, started_at, created_at, updated_at, created_trace_id, updated_trace_id)
                    VALUES (?, ?, 'ACTIVE', ?, 'envelope-v1', 1, ?, ?, ?, ?, ?)
                    """, sessionId, appointmentId, wrapped, now, now, now, traceId(), traceId());
            jdbc.update("UPDATE appointment SET status = 'IN_PROGRESS', started_at = ?, updated_at = ?, updated_trace_id = ? WHERE id = ? AND status = 'ACCEPTED'",
                    now, now, traceId(), appointmentId);
            audit(actor, "CONSULTATION_STARTED", appointmentId);
            return new SessionView(Long.toString(sessionId), Long.toString(appointmentId), "ACTIVE", now, null);
        } finally {
            Arrays.fill(dataKey, (byte) 0);
        }
    }

    @Transactional
    public SessionView complete(long appointmentId, AuthenticatedUser actor, String summary) {
        AppointmentRow appointment = lockAppointment(appointmentId);
        requireParticipant(appointment, actor);
        if (!"IN_PROGRESS".equals(appointment.status())) {
            throw new CounselingException(CounselingErrorCode.CONSULTATION_CONFLICT, "appointment is not in progress");
        }
        SessionRow session = lockSession(appointmentId);
        if (!"ACTIVE".equals(session.status())) {
            throw new CounselingException(CounselingErrorCode.CONSULTATION_CONFLICT, "session finalized");
        }
        String text = requiredText(summary, 5000);
        Instant now = Instant.now();
        byte[] key = decryptDataKey(session.wrappedDataKey(), session.id());
        byte[] nonce = newNonce();
        try {
            byte[] ciphertext = aesEncrypt(key, nonce, text.getBytes(StandardCharsets.UTF_8),
                    new Aad("consultation-record", session.id(), "summary").toBytes());
            jdbc.update("INSERT INTO consultation_record (session_id, summary_ciphertext, nonce, key_version, generated_at, created_trace_id) VALUES (?, ?, ?, 'envelope-v1', ?, ?)",
                    session.id(), ciphertext, nonce, now, traceId());
        } finally {
            Arrays.fill(key, (byte) 0);
        }
        jdbc.update("UPDATE consultation_session SET status = 'COMPLETED', ended_at = ?, ended_by = ?, updated_at = ?, updated_trace_id = ? WHERE id = ? AND status = 'ACTIVE'",
                now, actor.userId(), now, traceId(), session.id());
        jdbc.update("UPDATE appointment SET status = 'COMPLETED', completed_at = ?, updated_at = ?, updated_trace_id = ? WHERE id = ? AND status = 'IN_PROGRESS'",
                now, now, traceId(), appointmentId);
        jdbc.update("UPDATE counselor_slot SET status = 'COMPLETED', active_appointment_id = NULL, updated_at = ? WHERE active_appointment_id = ?",
                now, appointmentId);
        audit(actor, "CONSULTATION_COMPLETED", appointmentId);
        return new SessionView(Long.toString(session.id()), Long.toString(appointmentId), "COMPLETED", session.startedAt(), now);
    }

    @Transactional
    public MessageView sendMessage(long appointmentId, AuthenticatedUser actor, String clientMessageId, String content) {
        AppointmentRow appointment = appointment(appointmentId);
        requireParticipant(appointment, actor);
        String clientId = clientMessageId == null || clientMessageId.isBlank()
                ? UUID.randomUUID().toString() : clientMessageId.trim();
        if (clientId.length() > 36 || content == null || content.isBlank() || content.trim().length() > 5000) {
            throw new CounselingException(CounselingErrorCode.INVALID_REQUEST, "consultation message");
        }
        var duplicate = jdbc.query("SELECT id, sender_id, client_message_id, seq, ciphertext, nonce, sent_at FROM consultation_message WHERE session_id = (SELECT id FROM consultation_session WHERE appointment_id = ?) AND sender_id = ? AND client_message_id = ?",
                (rs, row) -> new StoredMessage(rs.getLong("id"), rs.getLong("sender_id"), rs.getString("client_message_id"),
                        rs.getLong("seq"), rs.getBytes("ciphertext"), rs.getBytes("nonce"), rs.getTimestamp("sent_at").toInstant()),
                appointmentId, actor.userId(), clientId).stream().findFirst();
        if (duplicate.isPresent()) return decryptMessage(duplicate.get(), appointmentId);

        SessionRow session = lockSession(appointmentId);
        if (!"ACTIVE".equals(session.status()) || !"IN_PROGRESS".equals(appointment.status())) {
            throw new CounselingException(CounselingErrorCode.CONSULTATION_CONFLICT, "session is not active");
        }
        long messageId = ids.getAsLong();
        long seq = session.nextSeq();
        Instant now = Instant.now();
        byte[] key = decryptDataKey(session.wrappedDataKey(), session.id());
        byte[] nonce = newNonce();
        try {
            byte[] ciphertext = aesEncrypt(key, nonce, content.trim().getBytes(StandardCharsets.UTF_8),
                    messageAad(session.id(), messageId, actor.userId(), seq));
            jdbc.update("INSERT INTO consultation_message (id, session_id, sender_id, client_message_id, seq, ciphertext, nonce, sent_at, created_trace_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    messageId, session.id(), actor.userId(), clientId, seq, ciphertext, nonce, now, traceId());
            jdbc.update("UPDATE consultation_session SET next_seq = next_seq + 1, updated_at = ?, updated_trace_id = ? WHERE id = ? AND status = 'ACTIVE'",
                    now, traceId(), session.id());
            return new MessageView(Long.toString(messageId), actor.userId(), clientId, seq, content.trim(), now);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    public long otherParticipantId(long appointmentId, AuthenticatedUser actor) {
        AppointmentRow appointment = appointment(appointmentId);
        requireParticipant(appointment, actor);
        return appointment.userId() == actor.userId() ? appointment.counselorId() : appointment.userId();
    }

    public List<MessageView> messages(long appointmentId, AuthenticatedUser actor, long beforeSeq, int limit) {
        AppointmentRow appointment = appointment(appointmentId);
        requireParticipant(appointment, actor);
        SessionRow session = session(appointmentId);
        int bounded = Math.max(1, Math.min(limit, 100));
        long cursor = beforeSeq <= 0 ? Long.MAX_VALUE : beforeSeq;
        byte[] key = decryptDataKey(session.wrappedDataKey(), session.id());
        try {
            return jdbc.query("SELECT id, sender_id, client_message_id, seq, ciphertext, nonce, sent_at FROM consultation_message WHERE session_id = ? AND seq < ? ORDER BY seq DESC LIMIT ?",
                    (rs, row) -> decryptMessage(new StoredMessage(rs.getLong("id"), rs.getLong("sender_id"), rs.getString("client_message_id"),
                            rs.getLong("seq"), rs.getBytes("ciphertext"), rs.getBytes("nonce"), rs.getTimestamp("sent_at").toInstant()), session, key),
                    session.id(), cursor, bounded);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    public RecordView record(long appointmentId, AuthenticatedUser actor) {
        AppointmentRow appointment = appointment(appointmentId);
        requireParticipant(appointment, actor);
        SessionRow session = session(appointmentId);
        var row = jdbc.query("SELECT summary_ciphertext, nonce, generated_at FROM consultation_record WHERE session_id = ?",
                (rs, n) -> new RecordRow(rs.getBytes(1), rs.getBytes(2), rs.getTimestamp(3).toInstant()), session.id()).stream().findFirst()
                .orElseThrow(() -> new CounselingException(CounselingErrorCode.CONSULTATION_NOT_FOUND, "record"));
        byte[] key = decryptDataKey(session.wrappedDataKey(), session.id());
        try {
            String summary = new String(aesDecrypt(key, row.nonce(), row.ciphertext(),
                    new Aad("consultation-record", session.id(), "summary").toBytes()), StandardCharsets.UTF_8);
            return new RecordView(Long.toString(session.id()), summary, row.generatedAt());
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    @Transactional(noRollbackFor = DuplicateKeyException.class)
    public ReviewView review(long appointmentId, AuthenticatedUser actor, int rating, String content) {
        AppointmentRow appointment = lockAppointment(appointmentId);
        if (appointment.userId() != actor.userId()) throw new CounselingException(CounselingErrorCode.ACCESS_DENIED, "reviewer");
        if (!"COMPLETED".equals(appointment.status()) || rating < 1 || rating > 5) {
            throw new CounselingException(CounselingErrorCode.REVIEW_CONFLICT, "appointment is not reviewable");
        }
        String text = optionalText(content, 2000);
        long id = ids.getAsLong();
        try {
            jdbc.update("INSERT INTO consultation_review (id, appointment_id, user_id, counselor_id, rating, content, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    id, appointmentId, actor.userId(), appointment.counselorId(), rating, text, Instant.now(), Instant.now());
        } catch (DuplicateKeyException duplicate) {
            throw new CounselingException(CounselingErrorCode.REVIEW_CONFLICT, "review already exists");
        }
        audit(actor, "CONSULTATION_REVIEWED", appointmentId);
        return reviewView(id);
    }

    @Transactional
    public ReviewView reply(long reviewId, AuthenticatedUser actor, String reply) {
        requireCounselor(actor);
        ReviewRow current = jdbc.query("SELECT id, appointment_id, counselor_id, rating, content, reply, created_at FROM consultation_review WHERE id = ? FOR UPDATE",
                (rs, row) -> new ReviewRow(rs.getLong("id"), rs.getLong("appointment_id"), rs.getLong("counselor_id"),
                        rs.getInt("rating"), rs.getString("content"), rs.getString("reply"), rs.getTimestamp("created_at").toInstant()), reviewId)
                .stream().findFirst().orElseThrow(() -> new CounselingException(CounselingErrorCode.CONSULTATION_NOT_FOUND, "review"));
        if (current.counselorId() != actor.userId() || current.reply() != null) {
            throw new CounselingException(CounselingErrorCode.REVIEW_CONFLICT, "review already replied");
        }
        String text = requiredText(reply, 2000);
        if (jdbc.update("UPDATE consultation_review SET reply = ?, replied_at = ?, updated_at = ? WHERE id = ? AND reply IS NULL",
                text, Instant.now(), Instant.now(), reviewId) != 1) {
            throw new CounselingException(CounselingErrorCode.REVIEW_CONFLICT, "review reply conflict");
        }
        audit(actor, "CONSULTATION_REVIEW_REPLY", reviewId);
        return reviewView(reviewId);
    }

    private AppointmentRow appointment(long appointmentId) {
        return jdbc.query("SELECT a.id, a.user_id, a.counselor_id, a.status, s.start_at_utc, s.end_at_utc FROM appointment a JOIN counselor_slot s ON s.id = a.slot_id WHERE a.id = ?",
                (rs, row) -> new AppointmentRow(rs.getLong("id"), rs.getLong("user_id"), rs.getLong("counselor_id"),
                        rs.getString("status"), rs.getTimestamp("start_at_utc").toInstant(), rs.getTimestamp("end_at_utc").toInstant()), appointmentId)
                .stream().findFirst().orElseThrow(() -> new CounselingException(CounselingErrorCode.APPOINTMENT_NOT_FOUND, "appointment"));
    }

    private AppointmentRow lockAppointment(long appointmentId) {
        return jdbc.query("SELECT a.id, a.user_id, a.counselor_id, a.status, s.start_at_utc, s.end_at_utc FROM appointment a JOIN counselor_slot s ON s.id = a.slot_id WHERE a.id = ? FOR UPDATE",
                (rs, row) -> new AppointmentRow(rs.getLong("id"), rs.getLong("user_id"), rs.getLong("counselor_id"),
                        rs.getString("status"), rs.getTimestamp("start_at_utc").toInstant(), rs.getTimestamp("end_at_utc").toInstant()), appointmentId)
                .stream().findFirst().orElseThrow(() -> new CounselingException(CounselingErrorCode.APPOINTMENT_NOT_FOUND, "appointment"));
    }

    private SessionRow session(long appointmentId) {
        return jdbc.query("SELECT id, appointment_id, status, wrapped_data_key, next_seq, started_at, ended_at FROM consultation_session WHERE appointment_id = ?",
                (rs, row) -> sessionRow(rs), appointmentId).stream().findFirst()
                .orElseThrow(() -> new CounselingException(CounselingErrorCode.CONSULTATION_NOT_FOUND, "session"));
    }

    private SessionRow lockSession(long appointmentId) {
        return jdbc.query("SELECT id, appointment_id, status, wrapped_data_key, next_seq, started_at, ended_at FROM consultation_session WHERE appointment_id = ? FOR UPDATE",
                (rs, row) -> sessionRow(rs), appointmentId).stream().findFirst()
                .orElseThrow(() -> new CounselingException(CounselingErrorCode.CONSULTATION_NOT_FOUND, "session"));
    }

    private java.util.Optional<SessionRow> findSession(long appointmentId) {
        return jdbc.query("SELECT id, appointment_id, status, wrapped_data_key, next_seq, started_at, ended_at FROM consultation_session WHERE appointment_id = ?",
                (rs, row) -> sessionRow(rs), appointmentId).stream().findFirst();
    }

    private SessionView sessionView(SessionRow row) {
        return new SessionView(Long.toString(row.id()), Long.toString(row.appointmentId()), row.status(), row.startedAt(), row.endedAt());
    }

    private void requireParticipant(AppointmentRow appointment, AuthenticatedUser actor) {
        if (actor == null || (appointment.userId() != actor.userId() && appointment.counselorId() != actor.userId())) {
            throw new CounselingException(CounselingErrorCode.ACCESS_DENIED, "consultation participant");
        }
    }

    private void requireCounselor(AuthenticatedUser actor) {
        if (actor == null || !actor.roles().contains(HeartIslandRoles.COUNSELOR)) {
            throw new CounselingException(CounselingErrorCode.ACCESS_DENIED, "counselor role");
        }
    }

    private byte[] decryptDataKey(byte[] wrapped, long sessionId) {
        return crypto.decryptPacked(wrapped, new Aad("consultation-session", sessionId, "data-key"));
    }

    private MessageView decryptMessage(StoredMessage message, long appointmentId) {
        SessionRow session = session(appointmentId);
        byte[] key = decryptDataKey(session.wrappedDataKey(), session.id());
        try {
            return decryptMessage(message, session, key);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    private MessageView decryptMessage(StoredMessage message, SessionRow session, byte[] key) {
        String text = new String(aesDecrypt(key, message.nonce(), message.ciphertext(),
                messageAad(session.id(), message.id(), message.senderId(), message.seq())), StandardCharsets.UTF_8);
        return new MessageView(Long.toString(message.id()), message.senderId(), message.clientMessageId(), message.seq(), text, message.sentAt());
    }

    private ReviewView reviewView(long reviewId) {
        return jdbc.query("SELECT id, appointment_id, counselor_id, rating, content, reply, created_at, replied_at FROM consultation_review WHERE id = ?",
                (rs, row) -> new ReviewView(Long.toString(rs.getLong("id")), Long.toString(rs.getLong("appointment_id")),
                        Long.toString(rs.getLong("counselor_id")), rs.getInt("rating"), rs.getString("content"), rs.getString("reply"),
                        rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("replied_at") == null ? null : rs.getTimestamp("replied_at").toInstant()), reviewId)
                .stream().findFirst().orElseThrow(() -> new CounselingException(CounselingErrorCode.CONSULTATION_NOT_FOUND, "review"));
    }

    private String requiredText(String value, int max) {
        if (value == null || value.isBlank() || value.trim().length() > max) {
            throw new CounselingException(CounselingErrorCode.INVALID_REQUEST, "text length");
        }
        return value.trim();
    }

    private String optionalText(String value, int max) {
        if (value == null || value.isBlank()) return null;
        return requiredText(value, max);
    }

    private byte[] newNonce() {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        return nonce;
    }

    private static byte[] messageAad(long sessionId, long messageId, long senderId, long seq) {
        return new Aad("consultation-message", messageId, sessionId + ":" + senderId + ":" + seq).toBytes();
    }

    private static byte[] aesEncrypt(byte[] key, byte[] nonce, byte[] plaintext, byte[] aad) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(GCM_TAG_BITS, nonce));
            cipher.updateAAD(aad);
            return cipher.doFinal(plaintext);
        } catch (Exception e) {
            throw new CounselingException(CounselingErrorCode.CONSULTATION_CONFLICT, "message encryption");
        }
    }

    private static byte[] aesDecrypt(byte[] key, byte[] nonce, byte[] ciphertext, byte[] aad) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(GCM_TAG_BITS, nonce));
            cipher.updateAAD(aad);
            return cipher.doFinal(ciphertext);
        } catch (Exception e) {
            throw new CounselingException(CounselingErrorCode.CONSULTATION_CONFLICT, "message decryption");
        }
    }

    private String traceId() { return traceContext.currentTraceId().orElseGet(TraceId::generate).value(); }

    private void audit(AuthenticatedUser actor, String action, long resourceId) {
        String roles = actor.roles().stream().sorted().map(role -> "\"" + role + "\"").collect(java.util.stream.Collectors.joining(",", "[", "]"));
        audit.writeWithBusinessTransaction(new AuditEvent(traceId(), TraceId.generate().value().substring(0, 16), actor.userId(), roles,
                action, "COUNSELING", Long.toString(resourceId), AuditResult.SUCCESS, null, 0L, Instant.now()));
    }

    private record AppointmentRow(long id, long userId, long counselorId, String status, Instant startAt, Instant endAt) { }
    private record SessionRow(long id, long appointmentId, String status, byte[] wrappedDataKey, long nextSeq, Instant startedAt, Instant endedAt) { }
    private record StoredMessage(long id, long senderId, String clientMessageId, long seq, byte[] ciphertext, byte[] nonce, Instant sentAt) { }
    private record RecordRow(byte[] ciphertext, byte[] nonce, Instant generatedAt) { }
    private record ReviewRow(long id, long appointmentId, long counselorId, int rating, String content, String reply, Instant createdAt) { }
    private static SessionRow sessionRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new SessionRow(rs.getLong("id"), rs.getLong("appointment_id"), rs.getString("status"), rs.getBytes("wrapped_data_key"),
                rs.getLong("next_seq"), rs.getTimestamp("started_at").toInstant(), rs.getTimestamp("ended_at") == null ? null : rs.getTimestamp("ended_at").toInstant());
    }

    public record SessionView(String id, String appointmentId, String status, Instant startedAt, Instant endedAt) { }
    public record MessageView(String id, long senderId, String clientMessageId, long seq, String content, Instant sentAt) { }
    public record RecordView(String sessionId, String summary, Instant generatedAt) { }
    public record ReviewView(String id, String appointmentId, String counselorId, int rating, String content,
                             String reply, Instant createdAt, Instant repliedAt) { }
}
