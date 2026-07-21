-- C-02R: extend outbox_event with envelope version, occurred_at, and lease fields.
-- This forward migration amends the baseline table created by V20260721090000.
-- It does NOT modify previously applied migration files.
--
-- Default choices are shaped by MySQL 8 strict mode (NO_ZERO_DATE / NO_ZERO_IN_DATE):
--   * occurred_at defaults to CURRENT_TIMESTAMP(6) for any existing rows added by
--     run-once dev installs, then immediately backfilled from created_at so the
--     commit time is treated as the original event time (see plan.md 5.8 rule 7).
--   * New rows always supply occurred_at explicitly via OutboxEventEnvelope, so the
--     default only fills the additive migration path on existing data.

ALTER TABLE outbox_event
    ADD COLUMN schema_version INT NOT NULL DEFAULT 1 AFTER traceparent,
    ADD COLUMN occurred_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) AFTER created_at,
    ADD COLUMN max_attempts INT NOT NULL DEFAULT 5 AFTER attempts,
    ADD COLUMN locked_by VARCHAR(100) NULL AFTER max_attempts,
    ADD COLUMN locked_at TIMESTAMP(6) NULL AFTER locked_by,
    ADD COLUMN last_published_at TIMESTAMP(6) NULL AFTER published_at;

-- Treat existing rows as if their business event occurred when they were enqueued.
UPDATE outbox_event SET occurred_at = created_at;

-- Add the recovery index that dispatchers use to find lease-expired PROCESSING rows.
CREATE INDEX idx_outbox_recovery ON outbox_event (status, locked_at, event_id);

-- Allow defaults for next_attempt_at and created_at so future inserts are not forced
-- to supply explicit values just to satisfy NOT NULL constraints. next_attempt_at is
-- made nullable because FAILED rows have no future attempt and don't need a tombstone.
ALTER TABLE outbox_event
    MODIFY COLUMN next_attempt_at TIMESTAMP(6) NULL DEFAULT CURRENT_TIMESTAMP(6),
    MODIFY COLUMN created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6);

-- Enforce envelope invariants at the database layer.
ALTER TABLE outbox_event
    ADD CONSTRAINT chk_outbox_schema_version CHECK (schema_version > 0),
    DROP CONSTRAINT chk_outbox_attempts,
    ADD CONSTRAINT chk_outbox_attempts CHECK (attempts >= 0 AND attempts <= max_attempts);