package cn.heartisland.common.persistence.outbox;

import java.time.Instant;

/**
 * Immutable row projection for {@code outbox_event}. Mappers either insert via
 * {@link OutboxEventEnvelope} or load a row through this projection for dispatch.
 *
 * <p>The projection deliberately avoids exposure of {@code payload_json}: dispatchers only
 * need envelopes and status metadata. Consumers in the notification module retrieve the
 * payload through their own narrow projection.
 */
public record OutboxEventRow(
        String eventId,
        String eventKey,
        String eventType,
        String aggregateType,
        String aggregateId,
        Long recipientId,
        String traceparent,
        int schemaVersion,
        Instant occurredAt,
        Instant createdAt,
        OutboxEventStatus status,
        int attempts,
        int maxAttempts,
        String lockedBy,
        Instant lockedAt,
        Instant nextAttemptAt,
        Instant publishedAt,
        String lastErrorCode,
        String lastErrorTraceId
) {
}