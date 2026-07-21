package cn.heartisland.common.persistence.outbox;

import java.time.Instant;
import java.util.List;

/**
 * Persistence boundary for the {@code outbox_event} table. Implementations are JdbcTemplate
 * backed because {@code SELECT ... FOR UPDATE SKIP LOCKED} and the conditional
 * {@code UPDATE} statements for state transitions are easier to reason about than
 * MyBatis-Plus dynamic conditions. MyBatis-Plus continues to own auditable entity tables.
 *
 * <p>Every method that mutates state assumes the caller is inside the transaction that
 * originally inserted the event or the dispatcher transaction; the mapper never opens
 * its own transaction.
 */
public interface OutboxEventMapper {

    /** Insert a brand new event with {@code status = PENDING}. Used in the business transaction. */
    void insert(OutboxEventEnvelope envelope);

    /** Backfill helper used by tests; not part of dispatch flow. */
    OutboxEventRow findById(String eventId);

    /**
     * Claim up to {@code batchSize} due {@code PENDING} events, turning them into
     * {@code PROCESSING} rows stamped with {@code lockedBy} and {@code lockedAt = now}.
     * The implementation uses {@code SELECT ... FOR UPDATE SKIP LOCKED} in a single
     * statement so concurrent dispatchers cannot grab the same row.
     */
    List<OutboxEventRow> claimPending(String lockedBy, int batchSize);

    /**
     * Mark a claimed event as published. Returns true when the conditional update matched
     * the row in {@code PROCESSING} and the supplied {@code lockedBy}. A false return means
     * the lease expired and {@link #recoverStale(java.time.Duration, java.time.Duration)}
     * already moved the row back to {@code PENDING}.
     */
    boolean markPublished(String eventId, String lockedBy);

    /**
     * Mark a claimed event as failed. {@code attempts} is incremented and compared against
     * {@code max_attempts}; once attempts reach {@code max_attempts} the row flips to
     * {@code FAILED}. Otherwise it returns to {@code PENDING} with a backoff scheduled at
     * {@code nextAttemptAt}. Returns the resulting row so the dispatcher can log the
     * {@code traceparent} that produced the error.
     */
    OutboxEventRow markOutcome(String eventId, String lockedBy, String errorCode, String errorTraceId, Instant nextAttemptAt);

    /**
     * Recover rows still stuck in {@code PROCESSING} past {@code lease}. For each, if
     * {@code attempts < max_attempts} the row returns to {@code PENDING} with
     * {@code next_attempt_at = now + retryBackoff}; otherwise it becomes {@code FAILED}
     * and the {@code last_error_code} records the lease expiry. Returns the number of rows
     * moved out of {@code PROCESSING}.
     */
    int recoverStale(java.time.Duration lease, java.time.Duration retryBackoff);

    /**
     * Delete published rows older than {@code retention}. Used by the outbox cleanup task
     * defined in {@code docs/plan.md} section 6.12 (first baseline: 7 days). Audit
     * continuation lives in {@code audit_log}; deleting published dispatch rows does not
     * affect business history.
     */
    int deletePublishedOlderThan(java.time.Duration retention);

    /**
     * Select the minimal summary of permanently failed rows older than {@code retention}.
     * The payload column is intentionally excluded so the cleanup task can export audit
     * metadata without copying potentially sensitive payload bodies.
     */
    List<OutboxEventRow> failedSummariesOlderThan(java.time.Duration retention);

    /**
     * Delete permanently failed rows older than {@code retention}. Callers must export a
     * summary via {@link #failedSummariesOlderThan(java.time.Duration)} and record manual
     * approval before invoking this destructive operation.
     */
    int deleteFailedOlderThan(java.time.Duration retention);
}