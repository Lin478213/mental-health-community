package cn.heartisland.common.persistence.outbox;

import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.Duration;
import java.util.List;

/**
 * Application-facing dispatcher service around {@link OutboxEventMapper}. It owns the
 * transactional boundaries required by {@code SELECT ... FOR UPDATE SKIP LOCKED} claims
 * and lease recovery. Callers provide only an opaque lease owner (their dispatcher name)
 * and receive already-cloned envelopes with the metadata they need for downstream
 * delivery; payloads are intentionally not surfaced here.
 */
public class OutboxDispatcher {

    private final OutboxEventMapper mapper;
    private final OutboxProperties properties;

    public OutboxDispatcher(OutboxEventMapper mapper, OutboxProperties properties) {
        this.mapper = mapper;
        this.properties = properties;
    }

    /**
     * Claim up to {@link OutboxProperties#getClaimBatchSize()} due PENDING events. The
     * returned rows are already stamped with the supplied {@code lockedBy} value. The
     * caller is responsible for invoking {@link #markPublished(String, String)} or
     * {@link #markRetryOrFailed(String, String, String, String)} inside the same outer
     * dispatcher transaction; this method dispatches the claim into its own short
     * transaction so concurrent dispatchers don't need to coordinate.
     */
    @Transactional
    public List<OutboxEventRow> claimPendingBatch(String lockedBy) {
        return mapper.claimPending(lockedBy, properties.getClaimBatchSize());
    }

    /**
     * Attempt to publish an event claimed by {@code lockedBy}. A {@code false} return means
     * the lease expired or another dispatcher stole the row; the caller should treat this
     * as a no-op and move on.
     */
    @Transactional
    public boolean markPublished(String eventId, String lockedBy) {
        return mapper.markPublished(eventId, lockedBy);
    }

    /**
     * Move a claimed event to its retry-terminal state. The dispatcher supplies a stable
     * {@code errorCode} (no internal class names) and the {@code errorTraceId} that lets
     * operators correlate the failure. A {@code null} {@code nextAttemptAt} is replaced by
     * {@code now + retryBackoff}.
     */
    @Transactional
    public OutboxEventRow markRetryOrFailed(String eventId, String lockedBy, String errorCode, String errorTraceId) {
        Instant nextAt = Instant.now().plus(properties.getRetryBackoff());
        return mapper.markOutcome(eventId, lockedBy, errorCode, errorTraceId, nextAt);
    }

    /**
     * Drop expired PROCESSING leases and push the underlying rows back to PENDING (or
     * FAILED if max attempts is exhausted). The dispatcher invokes this on every pass
     * before claiming new events so crashed executors don't stall the queue indefinitely.
     */
    @Transactional
    public int recoverStaleLeases() {
        return mapper.recoverStale(properties.getLease(), properties.getRetryBackoff());
    }

    /**
     * Delete PUBLISHED rows past their retention window. Eager cleanup shortens the queue
     * and avoids row bloat; audit continuity lives in {@code audit_log}, not the outbox.
     */
    @Transactional
    public int deletePublishedOlderThan(Duration retention) {
        return mapper.deletePublishedOlderThan(retention);
    }

    /**
     * Collect the minimal summary of permanently-failed rows past their retention window.
     * Callers (the A-01 admin endpoint in a later module) must record manual approval
     * for every returned row before issuing {@link #deleteFailedOlderThan(Duration)}.
     */
    @Transactional(readOnly = true)
    public List<OutboxEventRow> failedSummariesOlderThan(Duration retention) {
        return mapper.failedSummariesOlderThan(retention);
    }

    /**
     * Delete permanently-failed rows past their retention window. The caller MUST ensure
     * that human confirmation has been recorded before invoking; this method deliberately
     * does not check, because the audit check belongs to A-01 workflow.
     */
    @Transactional
    public int deleteFailedOlderThan(Duration retention) {
        return mapper.deleteFailedOlderThan(retention);
    }
}