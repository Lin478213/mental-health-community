package cn.heartisland.common.log.audit;

import java.time.Instant;
import java.util.Objects;

public record AuditEvent(String traceId, String spanId, Long actorId, String roleSnapshot, String action,
                         String resourceType, String resourceId, AuditResult result, String errorCode,
                         long durationMs, Instant occurredAt) {
    public AuditEvent {
        Objects.requireNonNull(traceId); Objects.requireNonNull(spanId); Objects.requireNonNull(roleSnapshot);
        Objects.requireNonNull(action); Objects.requireNonNull(resourceType); Objects.requireNonNull(resourceId);
        Objects.requireNonNull(result); Objects.requireNonNull(occurredAt);
        if (durationMs < 0) throw new IllegalArgumentException("durationMs must not be negative");
    }
}
