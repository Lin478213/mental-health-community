package cn.heartisland.notification.service;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.persistence.outbox.OutboxEventRow;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.notification.NotificationErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.function.LongSupplier;

import cn.heartisland.common.web.error.BusinessException;

public class NotificationService {
    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);
    private static final String CONSUMER = "notification.inbox";
    private static final int MAX_LIMIT = 100;
    private static final Set<String> SUPPORTED_EVENTS = Set.of(
            "user.session-revoked", "user.account-restricted", "user.password-reset",
            "volunteer-application.submitted", "volunteer-application.approved", "volunteer-application.rejected",
            "community.post-created", "community.comment-created", "community.post-liked", "community.user-followed",
            "moderation.report-submitted", "moderation.report-resolved", "moderation.content-status-changed",
            "moderation.crisis-escalated", "counselor-application.submitted", "counselor-application.needs-more-info",
            "counselor-application.approved", "counselor-application.rejected",
            "message.created", "message.reported", "message.conversation-ended",
            "appointment.submitted", "appointment.accepted", "appointment.rejected",
            "appointment.cancelled", "appointment.started", "appointment.completed",
            "consultation.ended", "consultation.reviewed");

    private final JdbcTemplate jdbc;
    private final LongSupplier ids;
    private final ObjectMapper objectMapper;
    private final SimpMessagingTemplate messaging;
    private final TraceContextView traceContext;

    public NotificationService(JdbcTemplate jdbc, LongSupplier ids, ObjectMapper objectMapper,
                               SimpMessagingTemplate messaging, TraceContextView traceContext) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.objectMapper = objectMapper;
        this.messaging = messaging;
        this.traceContext = traceContext;
    }

    @Transactional
    public void consume(OutboxEventRow event) {
        if (!SUPPORTED_EVENTS.contains(event.eventType()) || event.recipientId() == null) return;
        JsonNode payload = payload(event.eventId());
        NotificationSpec spec = specification(event, payload);
        long notificationId = ids.getAsLong();
        int inserted = jdbc.update("""
                INSERT IGNORE INTO notification
                    (id, recipient_id, type, actor_id, resource_type, resource_id, target_ref_id,
                     title, content, event_id, created_at, created_trace_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, notificationId, event.recipientId(), event.eventType(), spec.actorId(), spec.resourceType(),
                spec.resourceId(), spec.targetRefId(), spec.title(), spec.content(), event.eventId(),
                event.occurredAt(), traceId());
        jdbc.update("INSERT IGNORE INTO event_consumption (consumer_name, event_id, consumed_at, trace_id) VALUES (?, ?, ?, ?)",
                CONSUMER, event.eventId(), Instant.now(), traceId());
        if (inserted == 1) {
            try {
                messaging.convertAndSendToUser(Long.toString(event.recipientId()), "/queue/notifications",
                        notification(notificationId, event.eventType(), spec, event.occurredAt()));
            } catch (RuntimeException ex) {
                log.warn("Notification realtime delivery failed eventId={}", event.eventId());
            }
        }
    }

    public List<NotificationView> list(AuthenticatedUser actor, long cursor, int limit, boolean unreadOnly) {
        int bounded = Math.max(1, Math.min(limit, MAX_LIMIT));
        long before = cursor <= 0 ? Long.MAX_VALUE : cursor;
        String unread = unreadOnly ? " AND read_at IS NULL" : "";
        return jdbc.query("SELECT id, recipient_id, type, actor_id, resource_type, resource_id, target_ref_id, title, content, event_id, read_at, created_at FROM notification WHERE recipient_id = ? AND id < ?" + unread + " ORDER BY id DESC LIMIT ?",
                (rs, row) -> new NotificationView(Long.toString(rs.getLong("id")), rs.getString("type"),
                        rs.getObject("actor_id", Long.class), rs.getString("resource_type"), rs.getString("resource_id"),
                        rs.getString("target_ref_id"), rs.getString("title"), rs.getString("content"),
                        rs.getTimestamp("read_at") == null ? null : rs.getTimestamp("read_at").toInstant(),
                        rs.getTimestamp("created_at").toInstant()), actor.userId(), before, bounded);
    }

    public long unreadCount(AuthenticatedUser actor) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE recipient_id = ? AND read_at IS NULL", Long.class, actor.userId());
    }

    @Transactional
    public void markRead(long notificationId, AuthenticatedUser actor) {
        jdbc.update("UPDATE notification SET read_at = COALESCE(read_at, UTC_TIMESTAMP(6)) WHERE id = ? AND recipient_id = ?",
                notificationId, actor.userId());
    }

    @Transactional
    public void markAllRead(AuthenticatedUser actor) {
        jdbc.update("UPDATE notification SET read_at = UTC_TIMESTAMP(6) WHERE recipient_id = ? AND read_at IS NULL", actor.userId());
    }

    public TargetView target(long notificationId, AuthenticatedUser actor) {
        return jdbc.query("SELECT resource_type, resource_id, target_ref_id FROM notification WHERE id = ? AND recipient_id = ?",
                (rs, row) -> new TargetView(rs.getString("resource_type"), rs.getString("resource_id"), rs.getString("target_ref_id")),
                notificationId, actor.userId()).stream().findFirst()
                .orElseThrow(() -> new BusinessException(NotificationErrorCode.NOT_FOUND, "notification"));
    }

    private JsonNode payload(String eventId) {
        String json = jdbc.query("SELECT CAST(payload_json AS CHAR) FROM outbox_event WHERE event_id = ?",
                (rs, row) -> rs.getString(1), eventId).stream().findFirst().orElse("{}");
        try {
            return objectMapper.readTree(json);
        } catch (Exception ex) {
            throw new BusinessException(NotificationErrorCode.INVALID_REQUEST, "event payload");
        }
    }

    private NotificationSpec specification(OutboxEventRow event, JsonNode payload) {
        String type = event.eventType();
        String title = text(payload, "title", defaultTitle(type), 120);
        String content = text(payload, "content", defaultContent(type), 500);
        Long actorId = payloadLong(payload, "actorId");
        if (payload.path("anonymousActor").asBoolean(false)) actorId = null;
        String resourceType = textOrNull(payload, "resourceType", 64);
        String resourceId = textOrNull(payload, "resourceId", 64);
        String targetRef = textOrNull(payload, "targetRef", 36);
        if (resourceId != null && targetRef != null) {
            throw new BusinessException(NotificationErrorCode.INVALID_REQUEST, "notification target");
        }
        return new NotificationSpec(actorId, resourceType, resourceId, targetRef, title, content);
    }

    private static String defaultTitle(String type) {
        if (type.startsWith("appointment.")) return "预约状态更新";
        if (type.startsWith("consultation.")) return "咨询状态更新";
        if (type.startsWith("moderation.")) return "社区处理结果";
        if (type.startsWith("community.")) return "社区动态";
        if (type.startsWith("counselor-application.")) return "咨询师认证结果";
        if (type.startsWith("volunteer-application.")) return "志愿者申请结果";
        return "账号安全通知";
    }

    private static String defaultContent(String type) {
        int dot = type.lastIndexOf('.');
        return dot < 0 ? "你有一条新的站内通知" : "你的" + type.substring(0, dot) + "状态已更新";
    }

    private static String text(JsonNode node, String field, String fallback, int max) {
        String value = node.path(field).isTextual() ? node.path(field).asText().trim() : fallback;
        return value.isBlank() ? fallback : value.substring(0, Math.min(value.length(), max));
    }

    private static String textOrNull(JsonNode node, String field, int max) {
        if (!node.path(field).isValueNode() || node.path(field).isNull()) return null;
        String value = node.path(field).asText().trim();
        return value.isBlank() ? null : value.substring(0, Math.min(value.length(), max));
    }

    private static Long payloadLong(JsonNode node, String field) {
        if (!node.hasNonNull(field)) return null;
        try { return node.path(field).isNumber() ? node.path(field).longValue() : Long.valueOf(node.path(field).asText()); }
        catch (NumberFormatException ex) { return null; }
    }

    private NotificationView notification(long notificationId, String type, NotificationSpec spec, Instant createdAt) {
        return new NotificationView(Long.toString(notificationId), type, spec.actorId(), spec.resourceType(), spec.resourceId(), spec.targetRefId(),
                spec.title(), spec.content(), null, createdAt);
    }

    private String traceId() { return traceContext.currentTraceId().orElseGet(TraceId::generate).value(); }

    private record NotificationSpec(Long actorId, String resourceType, String resourceId, String targetRefId,
                                    String title, String content) { }

    public record NotificationView(String id, String type, Long actorId, String resourceType, String resourceId,
                                   String targetRef, String title, String content, Instant readAt, Instant createdAt) { }
    public record TargetView(String resourceType, String resourceId, String targetRef) { }
}
