package cn.heartisland.common.persistence.outbox;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.persistence.config.CommonPersistenceAutoConfiguration;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * C-02R integration evidence: forward migration applies cleanly, envelopes insert with the
 * full contract fields, dispatcher lease + recovery obeys {@code plan.md} section 5.8,
 * and end-state cleanup locks to published / failed rows only.
 */
@Testcontainers
@SpringBootTest(classes = OutboxDispatcherIntegrationTest.TestApplication.class)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OutboxDispatcherIntegrationTest {

    private static final TraceId ACTIVE_TRACE = TraceId.of("33333333333333333333333333333333");
    private static final TraceTraceparentSequence TRACE_WITNESS = new TraceTraceparentSequence();

    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4.5")
            .withDatabaseName("heart_island_test")
            .withUsername("heart_island")
            .withPassword("heart_island_test");

    @Autowired
    private OutboxEventMapper mapper;
    @Autowired
    private OutboxDispatcher dispatcher;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private OutboxProperties properties;
    @Autowired
    private HikariDataSource dataSource;

    @BeforeEach
    void resetOutbox() {
        jdbc.update("DELETE FROM outbox_event");
    }

    @AfterAll
    void closeConnectionsBeforeContainerStops() {
        dataSource.close();
    }

    @Test
    void forwardMigrationAddsEnvelopeColumnsWithoutTouchingBaselineScript() {
        // The forward migration must add columns named in plan.md 5.8 and database.md 12.1.
        // We check column presence via information_schema to lock the contract.
        var cols = jdbc.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_name = 'outbox_event' ORDER BY ordinal_position",
                String.class
        );
        assertThat(cols).contains(
                "schema_version", "occurred_at", "locked_by", "locked_at", "max_attempts", "last_published_at"
        );
        // Original baseline columns must remain untouched.
        assertThat(cols).contains(
                "event_id", "event_key", "event_type", "aggregate_type", "aggregate_id",
                "recipient_id", "payload_json", "traceparent", "status", "attempts",
                "next_attempt_at", "created_at", "published_at",
                "last_error_code", "last_error_trace_id"
        );
        // Recovery index used by dispatcher.
        var indexes = jdbc.queryForList(
                "SELECT index_name FROM information_schema.statistics WHERE table_name = 'outbox_event' AND index_name = 'idx_outbox_recovery'",
                String.class
        );
        assertThat(indexes).contains("idx_outbox_recovery");
    }

    @Test
    void insertPersistsEnvelopeWithSchemaVersionAndOccurredAt() {
        OutboxEventEnvelope envelope = envelope("user.session-revoked", "user-42");
        mapper.insert(envelope);

        OutboxEventRow row = mapper.findById(envelope.eventId());
        assertThat(row.status()).isEqualTo(OutboxEventStatus.PENDING);
        assertThat(row.attempts()).isZero();
        assertThat(row.maxAttempts()).isEqualTo(properties.getMaxAttempts());
        assertThat(row.schemaVersion()).isEqualTo(1);
        assertThat(row.occurredAt()).isNotNull();
        assertThat(row.eventType()).isEqualTo("user.session-revoked");
        assertThat(row.traceparent())
                .startsWith("00-" + ACTIVE_TRACE.value() + "-")
                .endsWith("-01");
    }

    @Test
    void contractViolationRejectsBlankEventKey() {
        assertThatThrownBy(() -> envelopeBuilder("user.session-revoked").eventKey(" ").build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("eventKey");
        assertThatThrownBy(() -> envelopeBuilder(" ").build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("eventType");
    }

    @Test
    void claimPendingLocksRowAndMarkPublishedClearsLease() {
        OutboxEventEnvelope envelope = envelope("community.post-created", "post-1");
        mapper.insert(envelope);

        var claimed = dispatcher.claimPendingBatch("dispatcher-1");
        assertThat(claimed).hasSize(1);
        assertThat(claimed.get(0).status()).isEqualTo(OutboxEventStatus.PROCESSING);
        assertThat(claimed.get(0).lockedBy()).isEqualTo("dispatcher-1");
        assertThat(claimed.get(0).lockedAt()).isNotNull();

        boolean published = dispatcher.markPublished(envelope.eventId(), "dispatcher-1");
        assertThat(published).isTrue();

        OutboxEventRow row = mapper.findById(envelope.eventId());
        assertThat(row.status()).isEqualTo(OutboxEventStatus.PUBLISHED);
        assertThat(row.lockedBy()).isNull();
        assertThat(row.lockedAt()).isNull();
        assertThat(row.publishedAt()).isNotNull();
    }

    @Test
    void markPublishedAfterLeaseExpiredReturnsFalse() {
        OutboxEventEnvelope envelope = envelope("message.created", "msg-1");
        mapper.insert(envelope);
        dispatcher.claimPendingBatch("dispatcher-1");

        // Force the lease to expire by rewinding the lock timestamp.
        backdateLock(envelope.eventId(), Duration.ofMinutes(5));
        dispatcher.recoverStaleLeases();

        // Now the locked_by no longer matches, markPublished must return false.
        boolean result = dispatcher.markPublished(envelope.eventId(), "dispatcher-1");
        assertThat(result).isFalse();
    }

    @Test
    void recoverStaleLeaseReturnsEventToPendingWithIncrementedAttempts() {
        OutboxEventEnvelope envelope = envelope("appointment.submitted", "appt-1");
        mapper.insert(envelope);

        dispatcher.claimPendingBatch("dispatcher-1");
        backdateLock(envelope.eventId(), Duration.ofMinutes(5));

        int recovered = dispatcher.recoverStaleLeases();
        assertThat(recovered).isOne();

        OutboxEventRow row = mapper.findById(envelope.eventId());
        assertThat(row.status()).isEqualTo(OutboxEventStatus.PENDING);
        assertThat(row.attempts()).isEqualTo(1);
        assertThat(row.lockedBy()).isNull();
        assertThat(row.lastErrorCode()).isEqualTo("OUTBOX_LEASE_EXPIRED");
    }

    @Test
    void recoverStaleLeaseAfterMaxAttemptsMovesRowToFailed() {
        OutboxEventEnvelope envelope = envelope("appointment.submitted", "appt-2");
        mapper.insert(envelope);
        // Exhaust retries by claiming and backdating several times.
        for (int attempt = 0; attempt < properties.getMaxAttempts(); attempt++) {
            dispatcher.claimPendingBatch("dispatcher-1");
            backdateLock(envelope.eventId(), Duration.ofMinutes(5));
            dispatcher.recoverStaleLeases();
        }
        OutboxEventRow row = mapper.findById(envelope.eventId());
        assertThat(row.status()).isEqualTo(OutboxEventStatus.FAILED);
        assertThat(row.attempts()).isEqualTo(properties.getMaxAttempts());
    }

    @Test
    void markOutcomeExplictlyFailsWhenMaxReached() {
        OutboxEventEnvelope envelope = envelope("notification.delivered", "note-1");
        // Configure a single-shot scenario by setting attempts/max on the row directly.
        mapper.insert(envelope);
        // Bring attempts to one below max, then explicitly fail to cross boundary.
        jdbc.update("UPDATE outbox_event SET attempts = ? WHERE event_id = ?",
                properties.getMaxAttempts() - 1, envelope.eventId());

        dispatcher.claimPendingBatch("dispatcher-1");
        OutboxEventRow row = dispatcher.markRetryOrFailed(
                envelope.eventId(), "dispatcher-1", "NOTIFICATION_DELIVERY_FAILED",
                ACTIVE_TRACE.value()
        );
        assertThat(row.status()).isEqualTo(OutboxEventStatus.FAILED);
        assertThat(row.lastErrorCode()).isEqualTo("NOTIFICATION_DELIVERY_FAILED");
        assertThat(row.lastErrorTraceId()).isEqualTo(ACTIVE_TRACE.value());
    }

    @Test
    void publishedRetentionCleanupDeletesOnlyOldPublishedRows() {
        OutboxEventEnvelope old = envelope("community.post-created", "old-1");
        OutboxEventEnvelope fresh = envelope("community.post-created", "fresh-1");
        mapper.insert(old);
        mapper.insert(fresh);

        markPublishedBackdated(old.eventId(), Duration.ofDays(8));
        markPublishedBackdated(fresh.eventId(), Duration.ZERO);

        int deleted = dispatcher.deletePublishedOlderThan(Duration.ofDays(7));
        assertThat(deleted).isOne();
        assertThat(mapper.findById(old.eventId())).isNull();
        assertThat(mapper.findById(fresh.eventId())).isNotNull();
    }

    @Test
    void failedSummaryAndDeleteActOnTerminalErrorsOnly() {
        OutboxEventEnvelope envelope = envelope("community.post-created", "failed-1");
        mapper.insert(envelope);
        markFailedBackdated(envelope.eventId(), Duration.ofDays(31));

        var summaries = dispatcher.failedSummariesOlderThan(Duration.ofDays(30));
        assertThat(summaries).hasSize(1);
        assertThat(summaries.get(0).eventId()).isEqualTo(envelope.eventId());

        int deleted = dispatcher.deleteFailedOlderThan(Duration.ofDays(30));
        assertThat(deleted).isOne();
        assertThat(mapper.findById(envelope.eventId())).isNull();
    }

    @Test
    void claimPendingDoesNotPickTerminalRowsWithNullNextAttempt() {
        OutboxEventEnvelope failed = envelope("community.post-created", "failed-null-next");
        mapper.insert(failed);
        jdbc.update("""
                UPDATE outbox_event SET status = 'FAILED', next_attempt_at = NULL
                WHERE event_id = ?
                """, failed.eventId());

        var claimed = dispatcher.claimPendingBatch("dispatcher-1");

        assertThat(claimed).isEmpty();
        assertThat(mapper.findById(failed.eventId()).status()).isEqualTo(OutboxEventStatus.FAILED);
    }

    // --- helpers ----------------------------------------------------------------

    private void markFailedBackdated(String eventId, Duration age) {
        jdbc.update("""
                UPDATE outbox_event SET
                    status = 'FAILED',
                    attempts = max_attempts,
                    occurred_at = UTC_TIMESTAMP(6) - INTERVAL ? SECOND
                WHERE event_id = ?
                """, age.toSeconds(), eventId);
    }

    private OutboxEventEnvelope envelope(String eventType, String aggregateId) {
        return envelopeBuilder(eventType).eventKey(UUID.randomUUID().toString())
                .aggregateId(aggregateId).build();
    }

    private OutboxEventEnvelope.Builder envelopeBuilder(String eventType) {
        return OutboxEventEnvelope.forEvent(TRACE_WITNESS, eventType)
                .eventKey(UUID.randomUUID().toString())
                .aggregateType(eventType.split("\\.")[0])
                .payloadJson("{}")
                .recipientId(null);
    }

    private void backdateLock(String eventId, Duration age) {
        jdbc.update("""
                UPDATE outbox_event SET locked_at = UTC_TIMESTAMP(6) - INTERVAL ? SECOND
                WHERE event_id = ?
                """, age.toSeconds(), eventId);
    }

    private void markPublishedBackdated(String eventId, Duration age) {
        jdbc.update("""
                UPDATE outbox_event SET
                    status = 'PUBLISHED',
                    published_at = UTC_TIMESTAMP(6) - INTERVAL ? SECOND,
                    locked_by = NULL, locked_at = NULL
                WHERE event_id = ?
                """, age.toSeconds(), eventId);
    }

    // Test trace context backed by a fixed ACTIVE_TRACE so envelope traceparents stay
    // deterministic across all tests in this class.
    static final class TraceTraceparentSequence implements TraceContextView {
        private final AtomicReference<TraceId> current = new AtomicReference<>(ACTIVE_TRACE);

        @Override
        public Optional<TraceId> currentTraceId() {
            return Optional.ofNullable(current.get());
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import(CommonPersistenceAutoConfiguration.class)
    static class TestApplication {
        @Bean
        TraceContextView traceContext() {
            return new TraceTraceparentSequence();
        }
    }
}
