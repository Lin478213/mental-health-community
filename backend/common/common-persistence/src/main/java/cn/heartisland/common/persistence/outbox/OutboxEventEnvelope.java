package cn.heartisland.common.persistence.outbox;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Builder for an {@code outbox_event} insert that guarantees the envelope required by
 * {@code docs/plan.md} section 5.8: immutable fields are validated before reaching the
 * mapper, so an event cannot be persisted half-built.
 *
 * <p>The envelope never includes sensitive payloads. The caller supplies the payload as an
 * already-sanitized JSON string; builders do not inspect or wrap it, preventing accidental
 * leakage of passwords, message bodies, consultation notes or qualification material.
 */
public final class OutboxEventEnvelope {
    private final String eventId;
    private final String eventKey;
    private final String eventType;
    private final String aggregateType;
    private final String aggregateId;
    private final Long recipientId;
    private final String payloadJson;
    private final String traceparent;
    private final int schemaVersion;
    private final Instant occurredAt;

    private OutboxEventEnvelope(Builder builder) {
        this.eventId = requireNonBlank("eventId", builder.eventId);
        this.eventKey = requireNonBlank("eventKey", builder.eventKey);
        this.eventType = requireNonBlank("eventType", builder.eventType);
        this.aggregateType = requireNonBlank("aggregateType", builder.aggregateType);
        this.aggregateId = requireNonBlank("aggregateId", builder.aggregateId);
        this.recipientId = builder.recipientId;
        this.payloadJson = requireNonBlank("payloadJson", builder.payloadJson);
        this.traceparent = requireNonBlank("traceparent", builder.traceparent);
        this.schemaVersion = builder.schemaVersion;
        this.occurredAt = Objects.requireNonNull(builder.occurredAt, "occurredAt");
        if (schemaVersion <= 0) {
            throw new IllegalArgumentException("schemaVersion must be a positive integer");
        }
    }

    private static String requireNonBlank(String field, String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }

    public String eventId() { return eventId; }
    public String eventKey() { return eventKey; }
    public String eventType() { return eventType; }
    public String aggregateType() { return aggregateType; }
    public String aggregateId() { return aggregateId; }
    public Long recipientId() { return recipientId; }
    public String payloadJson() { return payloadJson; }
    public String traceparent() { return traceparent; }
    public int schemaVersion() { return schemaVersion; }
    public Instant occurredAt() { return occurredAt; }

    /**
     * Build an envelope using a fresh W3C {@code traceparent} derived from the active trace.
     * The caller is expected to commit both business data and this envelope in the same
     * transaction; a missing trace context is treated as a programming error.
     */
    public static Builder forEvent(TraceContextView traceContext, String eventType) {
        TraceId traceId = traceContext.requireTraceId();
        // 00-<32 hex trace id>-<16 hex span id>-01
        String spanId = newSpanId(traceId);
        String traceparent = "00-" + traceId.value() + "-" + spanId + "-01";
        return new Builder(eventType).traceparent(traceparent).occurredAt(Instant.now());
    }

    static String newSpanId(TraceId traceId) {
        // 16 lowercase hex characters derived from the high bits of traceId to avoid
        // pulling in a crypto dependency for the envelope. Span ids are observation
        // hints, not security primitives.
        String value = traceId.value();
        return value.substring(0, 16);
    }

    public static final class Builder {
        private String eventId = UUID.randomUUID().toString();
        private String eventKey;
        private final String eventType;
        private String aggregateType;
        private String aggregateId;
        private Long recipientId;
        private String payloadJson = "{}";
        private String traceparent;
        private int schemaVersion = 1;
        private Instant occurredAt;

        Builder(String eventType) { this.eventType = eventType; }

        public Builder eventKey(String eventKey) { this.eventKey = eventKey; return this; }
        public Builder aggregateType(String aggregateType) { this.aggregateType = aggregateType; return this; }
        public Builder aggregateId(String aggregateId) { this.aggregateId = aggregateId; return this; }
        public Builder recipientId(Long recipientId) { this.recipientId = recipientId; return this; }
        public Builder payloadJson(String payloadJson) { this.payloadJson = payloadJson; return this; }
        public Builder schemaVersion(int schemaVersion) { this.schemaVersion = schemaVersion; return this; }
        public Builder occurredAt(Instant occurredAt) { this.occurredAt = occurredAt; return this; }
        Builder traceparent(String traceparent) { this.traceparent = traceparent; return this; }
        public Builder eventId(String eventId) { this.eventId = eventId; return this; }

        public OutboxEventEnvelope build() {
            return new OutboxEventEnvelope(this);
        }
    }

    }