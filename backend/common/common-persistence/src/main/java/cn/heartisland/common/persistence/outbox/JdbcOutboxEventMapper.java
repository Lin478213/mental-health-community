package cn.heartisland.common.persistence.outbox;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * JdbcTemplate implementation of {@link OutboxEventMapper}. SQL strings live here rather
 * than XML because the dispatch queries use MySQL-specific locking and conditional updates
 * that read better as plain SQL with comments than as MyBatis dynamic conditions.
 *
 * <p>Implementation notes:
 * <ul>
 *   <li>All times are UTC {@code TIMESTAMP(6)} columns. We convert via
 *       {@link ResultSet#getTimestamp(String)} because the JDBC driver returns
 *       {@link java.sql.Timestamp} which already extends {@link Instant}-compatible.</li>
 *   <li>Conditional updates include {@code status} and, where relevant, {@code locked_by}
 *       so concurrent dispatchers cannot mutate a row owned by another lease.</li>
 *   <li>{@link #claimPending} runs in a single statement using
 *       {@code SELECT ... FOR UPDATE SKIP LOCKED} so callers do not have to chain
 *       select then update themselves.</li>
 * </ul>
 */
public class JdbcOutboxEventMapper implements OutboxEventMapper {

    private final JdbcTemplate jdbc;

    public JdbcOutboxEventMapper(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final RowMapper<OutboxEventRow> ROW_MAPPER = (rs, rowNum) -> new OutboxEventRow(
            rs.getString("event_id"),
            rs.getString("event_key"),
            rs.getString("event_type"),
            rs.getString("aggregate_type"),
            rs.getString("aggregate_id"),
            (Long) rs.getObject("recipient_id"),
            rs.getString("traceparent"),
            rs.getInt("schema_version"),
            readInstant(rs, "occurred_at"),
            readInstant(rs, "created_at"),
            OutboxEventStatus.valueOf(rs.getString("status")),
            rs.getInt("attempts"),
            rs.getInt("max_attempts"),
            rs.getString("locked_by"),
            readInstant(rs, "locked_at"),
            readInstant(rs, "next_attempt_at"),
            readInstant(rs, "published_at"),
            rs.getString("last_error_code"),
            rs.getString("last_error_trace_id")
    );

    @Override
    public void insert(OutboxEventEnvelope envelope) {
        jdbc.update("""
                INSERT INTO outbox_event (
                    event_id, event_key, event_type, aggregate_type, aggregate_id,
                    recipient_id, payload_json, traceparent, schema_version, occurred_at,
                    status, attempts, max_attempts, next_attempt_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', 0, ?, UTC_TIMESTAMP(6))
                """,
                envelope.eventId(), envelope.eventKey(), envelope.eventType(),
                envelope.aggregateType(), envelope.aggregateId(), envelope.recipientId(),
                envelope.payloadJson(), envelope.traceparent(), envelope.schemaVersion(),
                Timestamp.from(envelope.occurredAt()),
                5
        );
    }

    @Override
    public OutboxEventRow findById(String eventId) {
        return jdbc.query(
                "SELECT * FROM outbox_event WHERE event_id = ?",
                ROW_MAPPER, eventId
        ).stream().findFirst().orElse(null);
    }

    @Override
    public List<OutboxEventRow> claimPending(String lockedBy, int batchSize) {
        // Use a single query that atomically selects and locks due PENDING rows, then
        // stamp them. We rely on the dispatcher wrapping both the SELECT ... FOR UPDATE
        // SKIP LOCKED and the UPDATE in a single short transaction, so this method does
        // NOT claim itself; the dispatcher in OutboxDispatcher wraps claimPending inside
        // a transactional update.
        List<OutboxEventRow> due = jdbc.query("""
                SELECT * FROM outbox_event
                WHERE status = 'PENDING'
                  AND (next_attempt_at <= UTC_TIMESTAMP(6) OR next_attempt_at IS NULL)
                ORDER BY next_attempt_at, event_id
                LIMIT ?
                FOR UPDATE SKIP LOCKED
                """, ROW_MAPPER, batchSize);
        if (due.isEmpty()) return due;
        Instant now = Instant.now();
        List<String> claimedIds = new java.util.ArrayList<>(due.size());
        for (OutboxEventRow row : due) {
            int updated = jdbc.update("""
                    UPDATE outbox_event SET
                        status = 'PROCESSING',
                        locked_by = ?, locked_at = ?
                    WHERE event_id = ? AND status = 'PENDING'
                    """,
                    lockedBy, Timestamp.from(now), row.eventId()
            );
            if (updated != 1) {
                throw new IllegalStateException("claim race lost for event " + row.eventId());
            }
            claimedIds.add(row.eventId());
        }
        // Return post-claim snapshots so callers see PROCESSING instead of stale PENDING.
        if (claimedIds.isEmpty()) return due;
        StringBuilder inClause = new StringBuilder("?");
        for (int i = 1; i < claimedIds.size(); i++) inClause.append(", ?");
        Object[] params = claimedIds.toArray();
        return jdbc.query(
                "SELECT * FROM outbox_event WHERE event_id IN (" + inClause + ")",
                ROW_MAPPER, params
        );
    }

    @Override
    public boolean markPublished(String eventId, String lockedBy) {
        int updated = jdbc.update("""
                UPDATE outbox_event SET
                    status = 'PUBLISHED',
                    published_at = UTC_TIMESTAMP(6),
                    last_published_at = UTC_TIMESTAMP(6),
                    locked_by = NULL, locked_at = NULL,
                    last_error_code = NULL, last_error_trace_id = NULL
                WHERE event_id = ?
                  AND status = 'PROCESSING'
                  AND locked_by = ?
                """, eventId, lockedBy);
        return updated == 1;
    }

    @Override
    public OutboxEventRow markOutcome(String eventId, String lockedBy, String errorCode, String errorTraceId, Instant nextAttemptAt) {
        // Read the row under the lease so we know attempts/max_attempts.
        OutboxEventRow row = jdbc.query("""
                SELECT * FROM outbox_event
                WHERE event_id = ? AND status = 'PROCESSING' AND locked_by = ?
                FOR UPDATE
                """, ROW_MAPPER, eventId, lockedBy).stream().findFirst().orElse(null);
        if (row == null) {
            throw new IllegalStateException("markOutcome failed: row not under lease " + eventId);
        }
        int nextAttempts = row.attempts() + 1;
        String resolvedErrorTrace = errorTraceId != null ? errorTraceId : TraceIdExtractor.fromTraceparent(row.traceparent());
        if (nextAttempts >= row.maxAttempts()) {
            jdbc.update("""
                    UPDATE outbox_event SET
                        status = 'FAILED',
                        attempts = ?, locked_by = NULL, locked_at = NULL,
                        last_error_code = ?, last_error_trace_id = ?,
                        next_attempt_at = NULL
                    WHERE event_id = ?
                      AND status = 'PROCESSING'
                      AND locked_by = ?
                    """, nextAttempts, errorCode, resolvedErrorTrace, eventId, lockedBy);
        } else {
            jdbc.update("""
                    UPDATE outbox_event SET
                        status = 'PENDING',
                        attempts = ?, locked_by = NULL, locked_at = NULL,
                        last_error_code = ?, last_error_trace_id = ?,
                        next_attempt_at = ?
                    WHERE event_id = ?
                      AND status = 'PROCESSING'
                      AND locked_by = ?
                    """, nextAttempts, errorCode, resolvedErrorTrace, Timestamp.from(nextAttemptAt), eventId, lockedBy);
        }
        return findById(eventId);
    }

    @Override
    public int recoverStale(Duration lease, Duration retryBackoff) {
        // Stale-lease recovery requeues an in-flight row so a different dispatcher can pick
        // it up immediately (plan.md 6.12: "PROCESSING 超过配置租约 → 原子恢复为 PENDING").
        // The retry backoff applies to dispatcher-reported failures, not to a failed worker
        // lease, so the new next_attempt_at is UTC now instead of now + backoff.
        Instant leaseCutoff = Instant.now().minus(lease);
        List<OutboxEventRow> stale = jdbc.query("""
                SELECT * FROM outbox_event
                WHERE status = 'PROCESSING' AND (locked_at <= ? OR locked_at IS NULL)
                """, ROW_MAPPER, Timestamp.from(leaseCutoff));
        if (stale.isEmpty()) return 0;
        int recovered = 0;
        // retryBackoff is currently unused for lease recovery; kept on the signature so the
        // dispatcher service exposes one uniform recovery path.
        if (retryBackoff == null) throw new IllegalArgumentException("retryBackoff must not be null");
        for (OutboxEventRow row : stale) {
            int nextAttempts = row.attempts() + 1;
            // Recover the originating trace id from the stored traceparent so operators can
            // tie the recovery back to the dispatch that stopped responding.
            String errorTraceId = TraceIdExtractor.fromTraceparent(row.traceparent());
            if (nextAttempts >= row.maxAttempts()) {
                int updated = jdbc.update("""
                        UPDATE outbox_event SET
                            status = 'FAILED', attempts = ?, locked_by = NULL, locked_at = NULL,
                            last_error_code = ?, last_error_trace_id = ?, next_attempt_at = NULL
                        WHERE event_id = ? AND status = 'PROCESSING'
                        """, nextAttempts, "OUTBOX_LEASE_EXPIRED", errorTraceId,
                        row.eventId());
                if (updated == 1) recovered++;
            } else {
                int updated = jdbc.update("""
                        UPDATE outbox_event SET
                            status = 'PENDING', attempts = ?, locked_by = NULL, locked_at = NULL,
                            last_error_code = ?, last_error_trace_id = ?, next_attempt_at = UTC_TIMESTAMP(6)
                        WHERE event_id = ? AND status = 'PROCESSING'
                        """, nextAttempts, "OUTBOX_LEASE_EXPIRED", errorTraceId,
                        row.eventId());
                if (updated == 1) recovered++;
            }
        }
        return recovered;
    }

    @Override
    public int deletePublishedOlderThan(Duration retention) {
        Instant cutoff = Instant.now().minus(retention);
        return jdbc.update("""
                DELETE FROM outbox_event
                WHERE status = 'PUBLISHED' AND published_at <= ?
                """, Timestamp.from(cutoff));
    }

    @Override
    public List<OutboxEventRow> failedSummariesOlderThan(Duration retention) {
        Instant cutoff = Instant.now().minus(retention);
        return jdbc.query("""
                SELECT event_id, event_key, event_type, aggregate_type, aggregate_id,
                       recipient_id, traceparent, schema_version, occurred_at, created_at,
                       status, attempts, max_attempts, locked_by, locked_at,
                       next_attempt_at, published_at, last_error_code, last_error_trace_id
                FROM outbox_event
                WHERE status = 'FAILED' AND occurred_at <= ?
                ORDER BY occurred_at, event_id
                """, ROW_MAPPER, Timestamp.from(cutoff));
    }

    @Override
    public int deleteFailedOlderThan(Duration retention) {
        Instant cutoff = Instant.now().minus(retention);
        return jdbc.update("""
                DELETE FROM outbox_event
                WHERE status = 'FAILED' AND occurred_at <= ?
                """, Timestamp.from(cutoff));
    }

    private static Instant readInstant(ResultSet rs, String column) throws SQLException {
        Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }
}
