package cn.heartisland.common.log.audit;

import org.springframework.jdbc.core.JdbcOperations;

/**
 * JDBC-backed {@link AuditWriter} targeted at the immutable {@code audit_log} table.
 * The bean accepts the broader {@link JdbcOperations} so it can be driven by either
 * a {@code JdbcTemplate} (production) or a test stub while staying inside whichever
 * transaction the caller started.
 */
public final class JdbcAuditWriter implements AuditWriter {
    private final JdbcOperations jdbc;
    public JdbcAuditWriter(JdbcOperations jdbc) { this.jdbc = jdbc; }

    @Override public void write(AuditEvent event) {
        jdbc.update("""
            INSERT INTO audit_log (trace_id, span_id, actor_id, role_snapshot, action, resource_type,
              resource_id, result, error_code, duration_ms, occurred_at)
            VALUES (?, ?, ?, CAST(? AS JSON), ?, ?, ?, ?, ?, ?, ?)
            """, event.traceId(), event.spanId(), event.actorId(), event.roleSnapshot(), event.action(),
            event.resourceType(), event.resourceId(), event.result().name(), event.errorCode(),
            event.durationMs(), event.occurredAt());
    }
}
