package cn.heartisland.messaging.service;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.log.audit.AuditEvent;
import cn.heartisland.common.log.audit.AuditResult;
import cn.heartisland.common.log.audit.TransactionalAuditService;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.common.web.error.BusinessException;
import cn.heartisland.messaging.MessagingErrorCode;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

public class MessagingService {
    private final JdbcTemplate jdbc;
    private final LongSupplier ids;
    private final TransactionalAuditService audit;
    private final TraceContextView traceContext;
    private final AnonymousMessagingService anonymousMessaging;

    public MessagingService(JdbcTemplate jdbc, LongSupplier ids, TransactionalAuditService audit, TraceContextView traceContext,
                            AnonymousMessagingService anonymousMessaging) {
        this.jdbc = jdbc; this.ids = ids; this.audit = audit; this.traceContext = traceContext;
        this.anonymousMessaging = anonymousMessaging;
    }

    @Transactional
    public RequestView createRequest(AuthenticatedUser actor, long recipientId, String greeting) {
        if (recipientId <= 0 || recipientId == actor.userId() || greeting == null || greeting.isBlank() || greeting.trim().length() > 1000)
            throw new BusinessException(MessagingErrorCode.REQUEST_INVALID, "request fields");
        requireUser(recipientId);
        if (blocked(actor.userId(), recipientId) || blocked(recipientId, actor.userId())) throw new BusinessException(MessagingErrorCode.BLOCKED, "blocked user");
        byte[] pair = pairKey(actor.userId(), recipientId);
        var existing = jdbc.query("SELECT id, sender_id, recipient_id, greeting, status, created_at FROM direct_message_request WHERE active_pair_key = ?",
                (rs, row) -> request(rs), pair).stream().findFirst();
        if (existing.isPresent()) return existing.get();
        long id = ids.getAsLong(); Instant now = Instant.now();
        try {
            jdbc.update("INSERT INTO direct_message_request (id, sender_id, recipient_id, pair_key, greeting, status, created_at, updated_at) VALUES (?, ?, ?, ?, ?, 'PENDING', ?, ?)",
                    id, actor.userId(), recipientId, pair, greeting.trim(), now, now);
        } catch (DuplicateKeyException ex) {
            return jdbc.query("SELECT id, sender_id, recipient_id, greeting, status, created_at FROM direct_message_request WHERE active_pair_key = ?",
                    (rs, row) -> request(rs), pair).stream().findFirst().orElseThrow(() -> new BusinessException(MessagingErrorCode.REQUEST_CONFLICT, "duplicate request"));
        }
        audit(actor.userId(), actor.roles(), "MESSAGE_REQUEST_CREATED", "MESSAGE_REQUEST", id);
        return new RequestView(Long.toString(id), actor.userId(), recipientId, greeting.trim(), "PENDING", now);
    }

    public List<RequestView> requests(AuthenticatedUser actor, String status) {
        String requested = status == null || status.isBlank() ? "PENDING" : status.trim().toUpperCase(Locale.ROOT);
        return jdbc.query("SELECT id, sender_id, recipient_id, greeting, status, created_at FROM direct_message_request WHERE (sender_id = ? OR recipient_id = ?) AND status = ? ORDER BY created_at DESC, id DESC LIMIT 100",
                (rs, row) -> request(rs), actor.userId(), actor.userId(), requested);
    }

    @Transactional
    public ConversationView accept(long requestId, AuthenticatedUser actor) {
        RequestRow request = lockRequest(requestId);
        if (request.recipientId() != actor.userId()) throw new BusinessException(MessagingErrorCode.ACCESS_DENIED, "request recipient");
        if (!"PENDING".equals(request.status())) throw new BusinessException(MessagingErrorCode.REQUEST_CONFLICT, "request finalized");
        Instant now = Instant.now();
        jdbc.update("UPDATE direct_message_request SET status = 'ACCEPTED', responded_at = ?, updated_at = ? WHERE id = ? AND status = 'PENDING'", now, now, requestId);
        byte[] pair = pairKey(request.senderId(), request.recipientId());
        long conversationId;
        var existing = jdbc.queryForList("SELECT id FROM direct_conversation WHERE pair_key = ? FOR UPDATE", Long.class, pair).stream().findFirst();
        if (existing.isPresent()) {
            conversationId = existing.get();
            jdbc.update("UPDATE direct_conversation SET status = 'ACTIVE', updated_at = ? WHERE id = ?", now, conversationId);
        } else {
            conversationId = ids.getAsLong();
            jdbc.update("INSERT INTO direct_conversation (id, pair_key, status, created_at, updated_at) VALUES (?, ?, 'ACTIVE', ?, ?)", conversationId, pair, now, now);
        }
        jdbc.update("INSERT IGNORE INTO direct_conversation_participant (conversation_id, user_id, joined_at) VALUES (?, ?, ?), (?, ?, ?)",
                conversationId, request.senderId(), now, conversationId, request.recipientId(), now);
        audit(actor.userId(), actor.roles(), "MESSAGE_REQUEST_ACCEPTED", "MESSAGE_REQUEST", requestId);
        return conversation(conversationId, actor.userId());
    }

    @Transactional
    public void rejectOrCancel(long requestId, AuthenticatedUser actor, boolean cancel) {
        RequestRow request = lockRequest(requestId);
        if ((cancel && request.senderId() != actor.userId()) || (!cancel && request.recipientId() != actor.userId()))
            throw new BusinessException(MessagingErrorCode.ACCESS_DENIED, "request participant");
        if (!"PENDING".equals(request.status())) throw new BusinessException(MessagingErrorCode.REQUEST_CONFLICT, "request finalized");
        String next = cancel ? "CANCELLED" : "REJECTED"; Instant now = Instant.now();
        jdbc.update("UPDATE direct_message_request SET status = ?, responded_at = ?, cancelled_at = ?, updated_at = ? WHERE id = ? AND status = 'PENDING'",
                next, now, cancel ? now : null, now, requestId);
        audit(actor.userId(), actor.roles(), "MESSAGE_REQUEST_" + next, "MESSAGE_REQUEST", requestId);
    }

    public List<ConversationView> conversations(AuthenticatedUser actor) {
        return jdbc.query("""
                SELECT c.id, c.status, c.last_message_at, c.next_seq,
                    (SELECT user_id FROM direct_conversation_participant p2 WHERE p2.conversation_id = c.id AND p2.user_id <> ?) other_user
                  FROM direct_conversation c JOIN direct_conversation_participant p ON p.conversation_id = c.id
                 WHERE p.user_id = ? AND p.left_at IS NULL ORDER BY c.last_message_at DESC, c.id DESC LIMIT 100
                """, (rs, row) -> new ConversationView(Long.toString(rs.getLong("id")), rs.getString("status"),
                rs.getObject("other_user", Long.class), rs.getLong("next_seq") - 1, rs.getTimestamp("last_message_at") == null ? null : rs.getTimestamp("last_message_at").toInstant()), actor.userId(), actor.userId());
    }

    public List<MessageView> messages(long conversationId, AuthenticatedUser actor, long beforeSeq, int limit) {
        requireParticipant(conversationId, actor.userId());
        int bounded = Math.max(1, Math.min(limit, 100));
        if (beforeSeq <= 0) beforeSeq = Long.MAX_VALUE;
        return jdbc.query("SELECT id, sender_id, client_message_id, seq, body, sent_at FROM direct_message WHERE conversation_id = ? AND seq < ? ORDER BY seq DESC LIMIT ?",
                (rs, row) -> message(rs), conversationId, beforeSeq, bounded);
    }

    @Transactional
    public MessageView send(long conversationId, AuthenticatedUser actor, String clientMessageId, String body) {
        requireParticipant(conversationId, actor.userId());
        if (body == null || body.isBlank() || body.trim().length() > 5000) throw new BusinessException(MessagingErrorCode.REQUEST_INVALID, "message body");
        if (clientMessageId == null || clientMessageId.isBlank()) clientMessageId = UUID.randomUUID().toString();
        else clientMessageId = clientMessageId.trim();
        if (clientMessageId.length() > 36) throw new BusinessException(MessagingErrorCode.REQUEST_INVALID, "client message id");
        var duplicate = jdbc.query("SELECT id, sender_id, client_message_id, seq, body, sent_at FROM direct_message WHERE conversation_id = ? AND sender_id = ? AND client_message_id = ?",
                (rs, row) -> message(rs), conversationId, actor.userId(), clientMessageId).stream().findFirst();
        if (duplicate.isPresent()) return duplicate.get();
        ConversationRow conversation = jdbc.query("SELECT status, next_seq FROM direct_conversation WHERE id = ? FOR UPDATE",
                (rs, row) -> new ConversationRow(rs.getString("status"), rs.getLong("next_seq")), conversationId).stream().findFirst()
                .orElseThrow(() -> new BusinessException(MessagingErrorCode.CONVERSATION_NOT_FOUND, "conversation"));
        if (!"ACTIVE".equals(conversation.status())) throw new BusinessException(MessagingErrorCode.CONVERSATION_CLOSED, "conversation status");
        long id = ids.getAsLong(); long seq = conversation.nextSeq(); Instant now = Instant.now();
        jdbc.update("INSERT INTO direct_message (id, conversation_id, sender_id, client_message_id, seq, body, sent_at, created_trace_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                id, conversationId, actor.userId(), clientMessageId, seq, body.trim(), now, traceId());
        jdbc.update("UPDATE direct_conversation SET next_seq = next_seq + 1, last_message_id = ?, last_message_at = ?, updated_at = ? WHERE id = ?", id, now, now, conversationId);
        return new MessageView(Long.toString(id), actor.userId(), clientMessageId, seq, body.trim(), now);
    }

    public long otherParticipantId(long conversationId, AuthenticatedUser actor) {
        requireParticipant(conversationId, actor.userId());
        return jdbc.query("SELECT user_id FROM direct_conversation_participant WHERE conversation_id = ? AND user_id <> ? AND left_at IS NULL",
                (rs, row) -> rs.getLong(1), conversationId, actor.userId()).stream().findFirst()
                .orElseThrow(() -> new BusinessException(MessagingErrorCode.CONVERSATION_NOT_FOUND, "conversation participant"));
    }

    @Transactional
    public void markRead(long conversationId, AuthenticatedUser actor, long seq) {
        requireParticipant(conversationId, actor.userId());
        long max = jdbc.queryForObject("SELECT COALESCE(MAX(seq), 0) FROM direct_message WHERE conversation_id = ?", Long.class, conversationId);
        jdbc.update("UPDATE direct_conversation_participant SET last_read_seq = GREATEST(last_read_seq, ?) WHERE conversation_id = ? AND user_id = ?", Math.min(Math.max(seq, 0), max), conversationId, actor.userId());
    }

    @Transactional
    public void block(long targetId, AuthenticatedUser actor, boolean blocked) {
        requireUser(targetId); if (targetId == actor.userId()) throw new BusinessException(MessagingErrorCode.REQUEST_INVALID, "cannot block self");
        if (blocked) jdbc.update("INSERT IGNORE INTO user_block (blocker_id, blocked_id, created_at) VALUES (?, ?, ?)", actor.userId(), targetId, Instant.now());
        else jdbc.update("DELETE FROM user_block WHERE blocker_id = ? AND blocked_id = ?", actor.userId(), targetId);
        if (blocked) jdbc.update("UPDATE direct_conversation c JOIN direct_conversation_participant p ON p.conversation_id = c.id SET c.status = 'CLOSED', c.updated_at = ? WHERE p.user_id = ? AND c.status = 'ACTIVE' AND EXISTS (SELECT 1 FROM direct_conversation_participant p2 WHERE p2.conversation_id = c.id AND p2.user_id = ?)", Instant.now(), actor.userId(), targetId);
        if (blocked) anonymousMessaging.closeForBlock(actor.userId(), targetId);
    }

    @Transactional
    public void reportMessage(long messageId, AuthenticatedUser actor, String reason, String description) {
        if (reason == null || reason.isBlank() || reason.length() > 30 || description != null && description.length() > 1000)
            throw new BusinessException(MessagingErrorCode.REQUEST_INVALID, "message report fields");
        Long conversation = jdbc.query("SELECT conversation_id FROM direct_message WHERE id = ?", (rs, row) -> rs.getLong(1), messageId).stream().findFirst()
                .orElseThrow(() -> new BusinessException(MessagingErrorCode.MESSAGE_NOT_FOUND, "message"));
        requireParticipant(conversation, actor.userId());
        try {
            jdbc.update("INSERT INTO message_report (id, message_id, reporter_id, reason_code, description, created_at) VALUES (?, ?, ?, ?, ?, ?)", ids.getAsLong(), messageId, actor.userId(), reason.trim().toUpperCase(Locale.ROOT), description, Instant.now());
        } catch (DuplicateKeyException ignored) { }
        audit(actor.userId(), actor.roles(), "MESSAGE_REPORTED", "DIRECT_MESSAGE", messageId);
    }

    private ConversationView conversation(long id, long actorId) {
        return jdbc.query("SELECT c.id, c.status, c.last_message_at, c.next_seq, (SELECT user_id FROM direct_conversation_participant p2 WHERE p2.conversation_id = c.id AND p2.user_id <> ?) other_user FROM direct_conversation c WHERE c.id = ?",
                (rs, row) -> new ConversationView(Long.toString(rs.getLong("id")), rs.getString("status"), rs.getObject("other_user", Long.class), rs.getLong("next_seq") - 1, rs.getTimestamp("last_message_at") == null ? null : rs.getTimestamp("last_message_at").toInstant()), actorId, id).stream().findFirst().orElseThrow(() -> new BusinessException(MessagingErrorCode.CONVERSATION_NOT_FOUND, "conversation"));
    }
    private RequestRow lockRequest(long id) { return jdbc.query("SELECT sender_id, recipient_id, status FROM direct_message_request WHERE id = ? FOR UPDATE", (rs, row) -> new RequestRow(rs.getLong(1), rs.getLong(2), rs.getString(3)), id).stream().findFirst().orElseThrow(() -> new BusinessException(MessagingErrorCode.REQUEST_NOT_FOUND, "request")); }
    private void requireParticipant(long conversationId, long userId) { if (jdbc.queryForObject("SELECT COUNT(*) FROM direct_conversation_participant WHERE conversation_id = ? AND user_id = ? AND left_at IS NULL", Integer.class, conversationId, userId) != 1) throw new BusinessException(MessagingErrorCode.ACCESS_DENIED, "conversation participant"); }
    private void requireUser(long id) { if (jdbc.queryForObject("SELECT COUNT(*) FROM app_user WHERE id = ? AND deleted = 0 AND status = 'ACTIVE'", Integer.class, id) != 1) throw new BusinessException(MessagingErrorCode.REQUEST_INVALID, "recipient account"); }
    private boolean blocked(long a, long b) { return jdbc.queryForObject("SELECT COUNT(*) FROM user_block WHERE blocker_id = ? AND blocked_id = ?", Integer.class, a, b) == 1; }
    private static byte[] pairKey(long a, long b) { try { String value = Math.min(a, b) + ":" + Math.max(a, b); return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)); } catch (Exception e) { throw new IllegalStateException(e); } }
    private String traceId() { return traceContext.currentTraceId().orElseGet(TraceId::generate).value(); }
    private void audit(long actorId, Set<String> roles, String action, String type, long resourceId) { audit.writeWithBusinessTransaction(new AuditEvent(traceId(), TraceId.generate().value().substring(0, 16), actorId, roles.stream().sorted().map(r -> "\"" + r + "\"").collect(java.util.stream.Collectors.joining(",", "[", "]")), action, type, Long.toString(resourceId), AuditResult.SUCCESS, null, 0L, Instant.now())); }
    private static RequestView request(java.sql.ResultSet rs) throws java.sql.SQLException { return new RequestView(Long.toString(rs.getLong("id")), rs.getLong("sender_id"), rs.getLong("recipient_id"), rs.getString("greeting"), rs.getString("status"), rs.getTimestamp("created_at").toInstant()); }
    private static MessageView message(java.sql.ResultSet rs) throws java.sql.SQLException { return new MessageView(Long.toString(rs.getLong("id")), rs.getLong("sender_id"), rs.getString("client_message_id"), rs.getLong("seq"), rs.getString("body"), rs.getTimestamp("sent_at").toInstant()); }
    private record RequestRow(long senderId, long recipientId, String status) { }
    private record ConversationRow(String status, long nextSeq) { }
    public record RequestView(String id, long senderId, long recipientId, String greeting, String status, Instant createdAt) { }
    public record ConversationView(String id, String status, Long otherUserId, long lastSeq, Instant lastMessageAt) { }
    public record MessageView(String id, long senderId, String clientMessageId, long seq, String body, Instant sentAt) { }
}
