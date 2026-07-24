package cn.heartisland.messaging.service;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.crypto.envelope.Aad;
import cn.heartisland.common.crypto.envelope.EnvelopeCryptoService;
import cn.heartisland.common.log.audit.AuditEvent;
import cn.heartisland.common.log.audit.AuditResult;
import cn.heartisland.common.log.audit.TransactionalAuditService;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.common.security.config.CommonSecurityProperties;
import cn.heartisland.common.scheduling.entity.CleanupResult;
import cn.heartisland.common.web.error.BusinessException;
import cn.heartisland.messaging.MessagingErrorCode;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.crypto.Mac;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

public class AnonymousMessagingService {
    private static final String ENVELOPE_KEY_VERSION = "envelope-v1";
    private static final int NONCE_BYTES = 12;
    private static final int KEY_BYTES = 32;
    private static final Duration RETENTION = Duration.ofDays(30);

    private final JdbcTemplate jdbc;
    private final LongSupplier ids;
    private final EnvelopeCryptoService crypto;
    private final CommonSecurityProperties security;
    private final TransactionalAuditService audit;
    private final TraceContextView traceContext;
    private final SecureRandom random = new SecureRandom();

    public AnonymousMessagingService(JdbcTemplate jdbc, LongSupplier ids, EnvelopeCryptoService crypto,
                                     CommonSecurityProperties security, TransactionalAuditService audit,
                                     TraceContextView traceContext) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.crypto = crypto;
        this.security = security;
        this.audit = audit;
        this.traceContext = traceContext;
    }

    @Transactional
    public GreetingView createGreeting(AuthenticatedUser actor, long sourceRefId, String greeting) {
        if (sourceRefId <= 0 || greeting == null || greeting.isBlank() || greeting.trim().length() > 1000) {
            throw new BusinessException(MessagingErrorCode.REQUEST_INVALID, "anonymous greeting fields");
        }
        byte[] recipientToken = sourceOwnerToken(sourceRefId);
        byte[] senderToken = lookupToken(actor.userId());
        if (MessageDigest.isEqual(senderToken, recipientToken)) {
            throw new BusinessException(MessagingErrorCode.REQUEST_INVALID, "cannot greet own post");
        }
        if (blockedByEitherToken(senderToken, recipientToken)) {
            throw new BusinessException(MessagingErrorCode.BLOCKED, "blocked user");
        }
        long id = ids.getAsLong();
        Instant now = Instant.now();
        byte[] greetingCiphertext = crypto.packEnvelope(crypto.encrypt(greeting.trim().getBytes(StandardCharsets.UTF_8),
                new Aad("anonymous-chat-request", id, "greeting")));
        byte[] senderCiphertext = requestIdentityEnvelope(id, "sender-user-id", actor.userId());
        try {
            jdbc.update("""
                    INSERT INTO anonymous_chat_request (id, source_ref_id, sender_lookup_token, sender_ciphertext,
                        recipient_lookup_token, greeting_ciphertext, key_version, status, created_at, updated_at, created_trace_id)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, ?)
                    """, id, sourceRefId, senderToken, senderCiphertext, recipientToken, greetingCiphertext,
                    ENVELOPE_KEY_VERSION, now, now, traceId());
        } catch (DuplicateKeyException ex) {
            return findGreeting(id, actor).orElseGet(() -> jdbc.query("""
                    SELECT id, source_ref_id, sender_lookup_token, recipient_lookup_token, status, greeting_ciphertext, created_at
                      FROM anonymous_chat_request
                     WHERE source_ref_id = ? AND sender_lookup_token = ? AND status = 'PENDING'
                    """, (rs, row) -> mapGreeting(rs, senderToken), sourceRefId, senderToken).stream().findFirst()
                    .orElseThrow(() -> new BusinessException(MessagingErrorCode.REQUEST_CONFLICT, "duplicate anonymous greeting")));
        }
        audit(actor, "ANONYMOUS_GREETING_CREATED", id);
        return new GreetingView(Long.toString(id), sourceRefId, "PENDING", greeting.trim(), false, now);
    }

    public List<GreetingView> greetings(AuthenticatedUser actor, String status) {
        String requested = status == null || status.isBlank() ? "PENDING" : status.trim().toUpperCase(Locale.ROOT);
        byte[] token = lookupToken(actor.userId());
        return jdbc.query("""
                SELECT id, source_ref_id, sender_lookup_token, recipient_lookup_token, status, greeting_ciphertext, created_at
                  FROM anonymous_chat_request
                 WHERE (sender_lookup_token = ? OR recipient_lookup_token = ?) AND status = ?
                 ORDER BY created_at DESC, id DESC LIMIT 100
                """, (rs, row) -> mapGreeting(rs, token), token, token, requested);
    }

    @Transactional
    public ConversationView accept(long requestId, AuthenticatedUser actor) {
        byte[] actorToken = lookupToken(actor.userId());
        RequestRow request = jdbc.query("""
                SELECT id, source_ref_id, sender_lookup_token, recipient_lookup_token, sender_ciphertext, status
                  FROM anonymous_chat_request WHERE id = ? FOR UPDATE
                """, (rs, row) -> new RequestRow(rs.getLong("id"), rs.getLong("source_ref_id"),
                rs.getBytes("sender_lookup_token"), rs.getBytes("recipient_lookup_token"),
                rs.getBytes("sender_ciphertext"), rs.getString("status")), requestId).stream().findFirst()
                .orElseThrow(() -> new BusinessException(MessagingErrorCode.REQUEST_NOT_FOUND, "anonymous greeting"));
        if (!MessageDigest.isEqual(actorToken, request.recipientToken())) {
            throw new BusinessException(MessagingErrorCode.ACCESS_DENIED, "anonymous greeting recipient");
        }
        if (!"PENDING".equals(request.status())) {
            throw new BusinessException(MessagingErrorCode.REQUEST_CONFLICT, "anonymous greeting finalized");
        }
        Instant now = Instant.now();
        long conversationId = ids.getAsLong();
        byte[] dataKey = randomKey();
        try {
            byte[] wrapped = crypto.packEnvelope(crypto.encrypt(dataKey,
                    new Aad("anonymous-conversation", conversationId, "data-key")));
            jdbc.update("""
                    INSERT INTO anonymous_conversation (id, request_id, status, wrapped_data_key, key_version,
                        started_at, created_at, updated_at) VALUES (?, ?, 'ACTIVE', ?, ?, ?, ?, ?)
                    """, conversationId, requestId, wrapped, ENVELOPE_KEY_VERSION, now, now, now);
            long senderParticipantId = ids.getAsLong();
            long recipientParticipantId = ids.getAsLong();
            long senderId = decryptIdentity(request.id(), "sender-user-id", request.senderCiphertext());
            String senderAlias = randomAlias();
            String recipientAlias = randomAlias(senderAlias);
            jdbc.update("""
                    INSERT INTO anonymous_participant (id, conversation_id, user_lookup_token, identity_ciphertext,
                        key_version, alias) VALUES (?, ?, ?, ?, ?, ?), (?, ?, ?, ?, ?, ?)
                    """, senderParticipantId, conversationId, request.senderToken(),
                    identityEnvelope(senderParticipantId, "user-id-binding", senderId), ENVELOPE_KEY_VERSION,
                    senderAlias, recipientParticipantId, conversationId, actorToken,
                    identityEnvelope(recipientParticipantId, "user-id-binding", actor.userId()), ENVELOPE_KEY_VERSION,
                    recipientAlias);
            jdbc.update("UPDATE anonymous_chat_request SET status = 'ACCEPTED', recipient_ciphertext = ?, responded_at = ?, updated_at = ? WHERE id = ? AND status = 'PENDING'",
                    requestIdentityEnvelope(request.id(), "recipient-user-id", actor.userId()), now, now, requestId);
            audit(actor, "ANONYMOUS_GREETING_ACCEPTED", requestId);
            return conversation(conversationId, actorToken);
        } finally {
            Arrays.fill(dataKey, (byte) 0);
        }
    }

    @Transactional
    public void exit(long conversationId, AuthenticatedUser actor) {
        byte[] token = lookupToken(actor.userId());
        requireParticipant(conversationId, token);
        Instant now = Instant.now();
        jdbc.update("UPDATE anonymous_conversation SET status = 'ENDED', ended_at = ?, purge_after = ?, updated_at = ? WHERE id = ? AND status = 'ACTIVE'",
                now, Timestamp.from(now.plus(RETENTION)), now, conversationId);
        jdbc.update("UPDATE anonymous_participant SET left_at = ? WHERE conversation_id = ? AND left_at IS NULL", now, conversationId);
        audit(actor, "ANONYMOUS_CONVERSATION_EXITED", conversationId);
    }

    public List<MessageView> messages(long conversationId, AuthenticatedUser actor, long beforeSeq, int limit) {
        byte[] token = lookupToken(actor.userId());
        ParticipantRow participant = requireParticipant(conversationId, token);
        int bounded = Math.max(1, Math.min(limit, 100));
        long cursor = beforeSeq <= 0 ? Long.MAX_VALUE : beforeSeq;
        byte[] key = conversationKey(conversationId);
        try {
            return jdbc.query("""
                    SELECT id, sender_participant_id, client_message_id, seq, ciphertext, nonce, sent_at, purged_at
                      FROM anonymous_message WHERE conversation_id = ? AND seq < ? ORDER BY seq DESC LIMIT ?
                    """, (rs, row) -> mapMessage(rs, conversationId, key, participant.id()), conversationId, cursor, bounded);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    @Transactional
    public MessageView send(long conversationId, AuthenticatedUser actor, String clientMessageId, String body) {
        byte[] token = lookupToken(actor.userId());
        ParticipantRow participant = requireParticipant(conversationId, token);
        if (body == null || body.isBlank() || body.trim().length() > 5000) {
            throw new BusinessException(MessagingErrorCode.REQUEST_INVALID, "anonymous message body");
        }
        String clientId = clientMessageId == null || clientMessageId.isBlank()
                ? UUID.randomUUID().toString() : clientMessageId.trim();
        if (clientId.length() > 36) throw new BusinessException(MessagingErrorCode.REQUEST_INVALID, "client message id");
        var duplicate = jdbc.query("SELECT id, sender_participant_id, client_message_id, seq, ciphertext, nonce, sent_at, purged_at FROM anonymous_message WHERE conversation_id = ? AND sender_participant_id = ? AND client_message_id = ?",
                (rs, row) -> new StoredMessage(rs.getLong("id"), rs.getLong("sender_participant_id"),
                        rs.getString("client_message_id"), rs.getLong("seq"), rs.getBytes("ciphertext"),
                        rs.getBytes("nonce"), rs.getTimestamp("sent_at")), conversationId, participant.id(), clientId).stream().findFirst();
        if (duplicate.isPresent()) {
            StoredMessage existing = duplicate.get();
            byte[] existingKey = conversationKey(conversationId);
            try {
                String existingBody = existing.ciphertext() == null || existing.nonce() == null ? null
                        : new String(aesDecrypt(existingKey, existing.nonce(), existing.ciphertext(),
                        messageAad(conversationId, existing.id(), existing.senderParticipantId(), existing.seq())), StandardCharsets.UTF_8);
                return new MessageView(Long.toString(existing.id()), existing.senderParticipantId(), existing.clientMessageId(),
                        existing.seq(), existingBody, existing.sentAt().toInstant());
            } finally {
                Arrays.fill(existingKey, (byte) 0);
            }
        }
        ConversationRow conversation = jdbc.query("SELECT status, wrapped_data_key FROM anonymous_conversation WHERE id = ? FOR UPDATE",
                (rs, row) -> new ConversationRow(rs.getString("status"), rs.getBytes("wrapped_data_key")), conversationId)
                .stream().findFirst().orElseThrow(() -> new BusinessException(MessagingErrorCode.CONVERSATION_NOT_FOUND, "anonymous conversation"));
        if (!"ACTIVE".equals(conversation.status()) || conversation.wrappedDataKey() == null) {
            throw new BusinessException(MessagingErrorCode.CONVERSATION_CLOSED, "anonymous conversation status");
        }
        long id = ids.getAsLong();
        long seq = jdbc.queryForObject("SELECT COALESCE(MAX(seq), 0) + 1 FROM anonymous_message WHERE conversation_id = ? FOR UPDATE", Long.class, conversationId);
        byte[] key = decryptDataKey(conversation.wrappedDataKey(), conversationId);
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            byte[] ciphertext = aesEncrypt(key, nonce, body.trim().getBytes(StandardCharsets.UTF_8), messageAad(conversationId, id, participant.id(), seq));
            Instant now = Instant.now();
            jdbc.update("INSERT INTO anonymous_message (id, conversation_id, sender_participant_id, client_message_id, seq, ciphertext, nonce, sent_at, created_trace_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    id, conversationId, participant.id(), clientId, seq, ciphertext, nonce, now, traceId());
            return new MessageView(Long.toString(id), participant.id(), clientId, seq, body.trim(), now);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    public long otherParticipantUserId(long conversationId, AuthenticatedUser actor) {
        byte[] token = lookupToken(actor.userId());
        ParticipantRow own = requireParticipant(conversationId, token);
        return jdbc.query("SELECT id, identity_ciphertext FROM anonymous_participant WHERE conversation_id = ? AND id <> ? AND left_at IS NULL",
                (rs, row) -> new OtherParticipant(rs.getLong("id"), rs.getBytes("identity_ciphertext")),
                conversationId, own.id()).stream().findFirst().map(other -> {
                    if (other.identityCiphertext() == null) {
                        throw new BusinessException(MessagingErrorCode.CONVERSATION_CLOSED, "anonymous participant identity purged");
                    }
                    try {
                        return Long.parseLong(new String(crypto.decryptPacked(other.identityCiphertext(),
                                new Aad("anonymous-participant", other.id(), "user-id-binding")), StandardCharsets.UTF_8));
                    } catch (RuntimeException ex) {
                        throw new BusinessException(MessagingErrorCode.CONVERSATION_NOT_FOUND, "anonymous participant");
                    }
                }).orElseThrow(() -> new BusinessException(MessagingErrorCode.CONVERSATION_NOT_FOUND, "anonymous participant"));
    }

    @Transactional
    public void markRead(long conversationId, AuthenticatedUser actor, long seq) {
        byte[] token = lookupToken(actor.userId());
        ParticipantRow participant = requireParticipant(conversationId, token);
        long max = jdbc.queryForObject("SELECT COALESCE(MAX(seq), 0) FROM anonymous_message WHERE conversation_id = ?", Long.class, conversationId);
        jdbc.update("UPDATE anonymous_participant SET last_read_seq = GREATEST(last_read_seq, ?) WHERE id = ?",
                Math.min(Math.max(seq, 0), max), participant.id());
    }

    @Transactional
    public void closeForBlock(long actorId, long targetId) {
        byte[] actorToken = lookupToken(actorId);
        byte[] targetToken = lookupToken(targetId);
        Instant now = Instant.now();
        jdbc.update("UPDATE anonymous_chat_request SET status = 'EXPIRED', responded_at = ?, purge_after = ?, updated_at = ? WHERE status = 'PENDING' AND ((sender_lookup_token = ? AND recipient_lookup_token = ?) OR (sender_lookup_token = ? AND recipient_lookup_token = ?))",
                now, Timestamp.from(now.plus(RETENTION)), now, actorToken, targetToken, targetToken, actorToken);
        jdbc.update("""
                UPDATE anonymous_conversation c JOIN anonymous_participant p1 ON p1.conversation_id = c.id
                    JOIN anonymous_participant p2 ON p2.conversation_id = c.id
                   SET c.status = 'ENDED', c.ended_at = ?, c.purge_after = ?, c.updated_at = ?
                 WHERE c.status = 'ACTIVE' AND p1.user_lookup_token = ? AND p2.user_lookup_token = ?
                """, now, Timestamp.from(now.plus(RETENTION)), now, actorToken, targetToken);
    }

    public CleanupResult cleanup(Instant cutoff, String ignoredCursor, int batchSize) {
        Instant now = Instant.now();
        List<Long> requestIds = jdbc.queryForList("SELECT id FROM anonymous_chat_request WHERE purge_after IS NOT NULL AND purge_after <= ? AND purged_at IS NULL ORDER BY id LIMIT ?", Long.class, Timestamp.from(cutoff), batchSize);
        for (Long id : requestIds) {
            jdbc.update("UPDATE anonymous_chat_request SET sender_lookup_token = NULL, sender_ciphertext = NULL, sender_nonce = NULL, recipient_lookup_token = NULL, recipient_ciphertext = NULL, recipient_nonce = NULL, greeting_ciphertext = NULL, greeting_nonce = NULL, purged_at = ?, updated_at = ? WHERE id = ? AND purged_at IS NULL", now, now, id);
        }
        List<Long> conversationIds = jdbc.queryForList("SELECT id FROM anonymous_conversation WHERE purge_after IS NOT NULL AND purge_after <= ? AND purged_at IS NULL ORDER BY id LIMIT ?", Long.class, Timestamp.from(cutoff), batchSize);
        for (Long id : conversationIds) {
            jdbc.update("UPDATE anonymous_message SET ciphertext = NULL, nonce = NULL, purged_at = ? WHERE conversation_id = ? AND purged_at IS NULL", now, id);
            jdbc.update("UPDATE anonymous_participant SET user_lookup_token = NULL, identity_ciphertext = NULL, nonce = NULL WHERE conversation_id = ?", id);
            jdbc.update("UPDATE anonymous_conversation SET wrapped_data_key = NULL, purged_at = ?, updated_at = ? WHERE id = ? AND purged_at IS NULL", now, now, id);
        }
        return new CleanupResult(requestIds.size() + conversationIds.size(), null, false);
    }

    private GreetingView mapGreeting(java.sql.ResultSet rs, byte[] viewerToken) throws java.sql.SQLException {
        byte[] sender = rs.getBytes("sender_lookup_token");
        byte[] recipient = rs.getBytes("recipient_lookup_token");
        String greeting = null;
        byte[] encrypted = rs.getBytes("greeting_ciphertext");
        if (encrypted != null) greeting = new String(crypto.decryptPacked(encrypted,
                new Aad("anonymous-chat-request", rs.getLong("id"), "greeting")), StandardCharsets.UTF_8);
        return new GreetingView(Long.toString(rs.getLong("id")), rs.getLong("source_ref_id"), rs.getString("status"),
                greeting, MessageDigest.isEqual(viewerToken, recipient), rs.getTimestamp("created_at").toInstant());
    }

    private java.util.Optional<GreetingView> findGreeting(long id, AuthenticatedUser actor) {
        byte[] token = lookupToken(actor.userId());
        return jdbc.query("SELECT id, source_ref_id, sender_lookup_token, recipient_lookup_token, status, greeting_ciphertext, created_at FROM anonymous_chat_request WHERE id = ?",
                (rs, row) -> mapGreeting(rs, token), id).stream().findFirst();
    }

    private byte[] sourceOwnerToken(long sourceRefId) {
        return jdbc.query("SELECT author_id FROM post WHERE id = ? AND visibility = 'PUBLIC' AND moderation_status = 'PASSED'",
                (rs, row) -> rs.getObject("author_id", Long.class), sourceRefId).stream().findFirst().map(this::lookupToken)
                .orElseGet(() -> jdbc.query("SELECT owner_lookup_token FROM anonymous_identity_link WHERE resource_type = 'POST' AND resource_id = ?",
                        (rs, row) -> rs.getBytes(1), sourceRefId).stream().findFirst().orElseThrow(() ->
                        new BusinessException(MessagingErrorCode.REQUEST_INVALID, "source post unavailable")));
    }

    private boolean blockedByEitherToken(byte[] a, byte[] b) {
        return jdbc.query("SELECT blocker_id, blocked_id FROM user_block", (rs, row) -> new long[]{rs.getLong(1), rs.getLong(2)})
                .stream().anyMatch(pair -> (MessageDigest.isEqual(a, lookupToken(pair[0])) && MessageDigest.isEqual(b, lookupToken(pair[1])))
                        || (MessageDigest.isEqual(b, lookupToken(pair[0])) && MessageDigest.isEqual(a, lookupToken(pair[1]))));
    }

    private ParticipantRow requireParticipant(long conversationId, byte[] token) {
        return jdbc.query("SELECT id, user_lookup_token FROM anonymous_participant WHERE conversation_id = ? AND user_lookup_token = ? AND left_at IS NULL",
                (rs, row) -> new ParticipantRow(rs.getLong("id"), rs.getBytes("user_lookup_token")), conversationId, token).stream().findFirst()
                .orElseThrow(() -> new BusinessException(MessagingErrorCode.ACCESS_DENIED, "anonymous participant"));
    }

    private ConversationView conversation(long conversationId, byte[] token) {
        return jdbc.query("SELECT p.alias own_alias, p.last_read_seq, c.status, c.id, p2.alias other_alias FROM anonymous_conversation c JOIN anonymous_participant p ON p.conversation_id = c.id JOIN anonymous_participant p2 ON p2.conversation_id = c.id AND p2.id <> p.id WHERE c.id = ? AND p.user_lookup_token = ?",
                (rs, row) -> new ConversationView(Long.toString(rs.getLong("id")), rs.getString("status"), rs.getString("own_alias"), rs.getString("other_alias"), rs.getLong("last_read_seq")), conversationId, token).stream().findFirst()
                .orElseThrow(() -> new BusinessException(MessagingErrorCode.CONVERSATION_NOT_FOUND, "anonymous conversation"));
    }

    private MessageView mapMessage(java.sql.ResultSet rs, long conversationId, byte[] key, long viewerParticipantId) throws java.sql.SQLException {
        byte[] ciphertext = rs.getBytes("ciphertext");
        byte[] nonce = rs.getBytes("nonce");
        long id = rs.getLong("id");
        long seq = rs.getLong("seq");
        String body = ciphertext == null || nonce == null ? null : new String(aesDecrypt(key, nonce, ciphertext, messageAad(conversationId, id, rs.getLong("sender_participant_id"), seq)), StandardCharsets.UTF_8);
        return new MessageView(Long.toString(id), rs.getLong("sender_participant_id"), rs.getString("client_message_id"), seq, body, rs.getTimestamp("sent_at").toInstant());
    }

    private byte[] conversationKey(long conversationId) {
        byte[] wrapped = jdbc.query("SELECT wrapped_data_key FROM anonymous_conversation WHERE id = ?", (rs, row) -> rs.getBytes(1), conversationId).stream().findFirst()
                .orElseThrow(() -> new BusinessException(MessagingErrorCode.CONVERSATION_NOT_FOUND, "anonymous conversation"));
        return wrapped == null ? new byte[0] : decryptDataKey(wrapped, conversationId);
    }

    private byte[] decryptDataKey(byte[] wrapped, long conversationId) {
        return crypto.decryptPacked(wrapped, new Aad("anonymous-conversation", conversationId, "data-key"));
    }

    private byte[] identityEnvelope(long resourceId, String purpose, long userId) {
        return crypto.packEnvelope(crypto.encrypt(Long.toString(userId).getBytes(StandardCharsets.UTF_8),
                new Aad("anonymous-participant", resourceId, purpose)));
    }

    private byte[] requestIdentityEnvelope(long requestId, String purpose, long userId) {
        return crypto.packEnvelope(crypto.encrypt(Long.toString(userId).getBytes(StandardCharsets.UTF_8),
                new Aad("anonymous-chat-request", requestId, purpose)));
    }

    private long decryptIdentity(long resourceId, String purpose, byte[] packed) {
        return Long.parseLong(new String(crypto.decryptPacked(packed, new Aad("anonymous-chat-request", resourceId, purpose)), StandardCharsets.UTF_8));
    }

    private byte[] lookupToken(long userId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(security.getJwtSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(Long.toString(userId).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("cannot create anonymous lookup token", e);
        }
    }

    private byte[] randomKey() {
        byte[] key = new byte[KEY_BYTES];
        random.nextBytes(key);
        return key;
    }

    private String randomAlias() {
        byte[] value = new byte[8];
        random.nextBytes(value);
        return "island-" + HexFormat.of().formatHex(value);
    }

    private String randomAlias(String otherAlias) {
        String candidate;
        do {
            candidate = randomAlias();
        } while (candidate.equals(otherAlias));
        return candidate;
    }

    private static byte[] messageAad(long conversationId, long messageId, long participantId, long seq) {
        return new Aad("anonymous-message", messageId, conversationId + ":" + participantId + ":" + seq).toBytes();
    }

    private static byte[] aesEncrypt(byte[] key, byte[] nonce, byte[] plaintext, byte[] aad) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
            cipher.updateAAD(aad);
            return cipher.doFinal(plaintext);
        } catch (Exception e) { throw new IllegalStateException("anonymous encryption failed", e); }
    }

    private static byte[] aesDecrypt(byte[] key, byte[] nonce, byte[] ciphertext, byte[] aad) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
            cipher.updateAAD(aad);
            return cipher.doFinal(ciphertext);
        } catch (Exception e) { throw new BusinessException(MessagingErrorCode.MESSAGE_NOT_FOUND, "anonymous message unavailable"); }
    }

    private String traceId() { return traceContext.currentTraceId().orElseGet(TraceId::generate).value(); }
    private void audit(AuthenticatedUser actor, String action, long resourceId) {
        String roles = actor.roles().stream().sorted().map(r -> "\"" + r + "\"").collect(java.util.stream.Collectors.joining(",", "[", "]"));
        audit.writeWithBusinessTransaction(new AuditEvent(traceId(), TraceId.generate().value().substring(0, 16), actor.userId(), roles,
                action, "ANONYMOUS_CHAT", Long.toString(resourceId), AuditResult.SUCCESS, null, 0L, Instant.now()));
    }

    public record GreetingView(String id, long sourceRefId, String status, String greeting, boolean incoming, Instant createdAt) { }
    public record ConversationView(String id, String status, String ownAlias, String otherAlias, long lastReadSeq) { }
    public record MessageView(String id, long senderParticipantId, String clientMessageId, long seq, String body, Instant sentAt) { }
    private record RequestRow(long id, long sourceRefId, byte[] senderToken, byte[] recipientToken, byte[] senderCiphertext, String status) { }
    private record ParticipantRow(long id, byte[] token) { }
    private record OtherParticipant(long id, byte[] identityCiphertext) { }
    private record ConversationRow(String status, byte[] wrappedDataKey) { }
    private record StoredMessage(long id, long senderParticipantId, String clientMessageId, long seq,
                                 byte[] ciphertext, byte[] nonce, Timestamp sentAt) { }
}
