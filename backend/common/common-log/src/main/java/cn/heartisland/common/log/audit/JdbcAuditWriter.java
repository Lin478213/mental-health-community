package cn.heartisland.common.log.audit;

import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcAuditWriter implements AuditWriter {
    private final JdbcTemplate jdbc;
    public JdbcAuditWriter(JdbcTemplate jdbc) { this.jdbc = jdbc; }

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
