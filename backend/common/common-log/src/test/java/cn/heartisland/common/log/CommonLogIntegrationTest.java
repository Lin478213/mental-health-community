package cn.heartisland.common.log;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.log.audit.AuditEvent;
import cn.heartisland.common.log.audit.AuditResult;
import cn.heartisland.common.log.audit.AuditWriter;
import cn.heartisland.common.log.audit.JdbcAuditWriter;
import cn.heartisland.common.log.audit.TransactionalAuditService;
import cn.heartisland.common.log.config.CommonLogAutoConfiguration;
import cn.heartisland.common.log.context.TraceMdcTaskDecorator;
import cn.heartisland.common.persistence.config.CommonPersistenceAutoConfiguration;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.tracing.CurrentTraceContext;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.opentelemetry.OpenTelemetryAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.tracing.OpenTelemetryTracingAutoConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * C-03 integration evidence: the OpenTelemetry bridge wired through
 * {@code micrometer-tracing-bridge-otel} + the SDK actually forges a W3C Trace Context,
 * {@link MicrometerTraceContextView} reads the live trace id from the active span,
 * {@link TransactionalAuditService#writeWithBusinessTransaction(AuditEvent)} persists the
 * matching trace id into {@code audit_log} within the same transaction as the business
 * row, async tasks ran through {@link TraceMdcTaskDecorator} carry the trace id into the
 * child thread's MDC, and an audit writer failure rolls back the surrounding transaction
 * (fail-closed for high-risk ops).
 */
@Testcontainers
@SpringBootTest(
        classes = CommonLogIntegrationTest.TestApplication.class
)
@AutoConfigureObservability
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CommonLogIntegrationTest {

    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4.5")
            .withDatabaseName("heart_island_log_test")
            .withUsername("heart_island")
            .withPassword("heart_island_test");

    @Autowired
    private Tracer tracer;
    @Autowired
    private CurrentTraceContext currentTraceContext;
    @Autowired
    private TraceContextView traceContextView;
    @Autowired
    private JdbcAuditWriter jdbcAuditWriter;
    @Autowired
    private TransactionalAuditService auditService;
    @Autowired
    private TraceMdcTaskDecorator traceMdcDecorator;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager txManager;
    @Autowired
    private HikariDataSource dataSource;

    @BeforeEach
    void cleanupWitnessTables() {
        jdbc.update("DELETE FROM audit_log");
        jdbc.update("DELETE FROM audit_witness_record");
    }

    @AfterAll
    void closeDataSource() {
        dataSource.close();
    }

    @Test
    void micrometerTraceContextViewReadsLiveSpanId() {
        Span span = tracer.nextSpan().name("trace-context-read").start();
        AtomicReference<String> seenTraceId = new AtomicReference<>();
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            seenTraceId.set(traceContextView.requireTraceId().value());
        } finally {
            span.end();
        }
        assertThat(seenTraceId.get())
                .isEqualTo(span.context().traceId())
                .hasSize(32)
                .matches("[0-9a-f]{32}");
    }

    @Test
    void auditLogPersistsSameTraceIdAsActiveSpan() {
        Span span = tracer.nextSpan().name("audit-log-trace-association").start();
        AtomicReference<String> expectedTraceId = new AtomicReference<>();
        AtomicReference<String> expectedSpanId = new AtomicReference<>();
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            expectedTraceId.set(traceContextView.requireTraceId().value());
            expectedSpanId.set(span.context().spanId());

            AuditEvent event = new AuditEvent(
                    expectedTraceId.get(), expectedSpanId.get(), 42L, "[\"ADMIN\"]",
                    "USER_PASSWORD_RESET", "user", "42",
                    AuditResult.SUCCESS, null,
                    Duration.ofMillis(13).toMillis(),
                    Clock.systemUTC().instant()
            );
            auditService.writeWithBusinessTransaction(event);
        } finally {
            span.end();
        }

        Integer matches = jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_log WHERE trace_id = ?",
                Integer.class, expectedTraceId.get()
        );
        assertThat(matches).isEqualTo(1);

        String storedSpanId = jdbc.queryForObject(
                "SELECT span_id FROM audit_log WHERE trace_id = ?",
                String.class, expectedTraceId.get()
        );
        assertThat(storedSpanId).isEqualTo(expectedSpanId.get());
    }

    @Test
    void traceMdcTaskDecoratorPropagatesContextIntoChildThread() throws Exception {
        Span parent = tracer.nextSpan().name("async-parent").start();
        AtomicReference<String> parentTraceId = new AtomicReference<>();
        AtomicReference<String> childTraceId = new AtomicReference<>();
        AtomicReference<String> childMdcTrace = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        try (Tracer.SpanInScope ignored = tracer.withSpan(parent)) {
            parentTraceId.set(parent.context().traceId());

            ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "trace-async-worker");
                return t;
            });
            Runnable task = traceMdcDecorator.decorate(() -> {
                Span here = tracer.currentSpan();
                childTraceId.set(here == null ? null : here.context().traceId());
                childMdcTrace.set(MDC.get("traceId"));
                done.countDown();
            });
            executor.submit(task);
            assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
            executor.shutdownNow();
        } finally {
            parent.end();
        }

        assertThat(childTraceId.get()).isEqualTo(parentTraceId.get());
        assertThat(childMdcTrace.get()).isEqualTo(parentTraceId.get());
    }

    @Test
    void auditWriterFailureRollsBackSurroundingBusinessTransaction() {
        // App context wires the failing audit writer bean under the name "failingAuditWriter"
        // so a separate TransactionalAuditService instances writes inside its own tx and
        // throws. The outer business tx must roll back, leaving zero witness rows.
        AuditWriter failing = event -> { throw new RuntimeException("audit write failed"); };
        TransactionalAuditService failingAuditService = new TransactionalAuditService(failing);
        Span span = tracer.nextSpan().name("audit-fail-close").start();

        TransactionTemplate tx = new TransactionTemplate(txManager);
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                jdbc.update(
                        "INSERT INTO audit_witness_record (payload, created_trace_id) VALUES (?, ?)",
                        "witness", span.context().traceId()
                );
                failingAuditService.writeWithBusinessTransaction(auditEventFor(span));
            })).isInstanceOf(RuntimeException.class).hasMessageContaining("audit write failed");

            Integer witnessRows = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM audit_witness_record", Integer.class
            );
            assertThat(witnessRows).isZero();
        } finally {
            span.end();
        }
    }

    @Test
    void auditWriterRollbackPersistsForSuccessfulPath() {
        Span span = tracer.nextSpan().name("audit-success-close").start();
        TransactionTemplate tx = new TransactionTemplate(txManager);
        AtomicReference<String> traceIdSeen = new AtomicReference<>();
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            traceIdSeen.set(span.context().traceId());
            tx.executeWithoutResult(status -> {
                jdbc.update(
                        "INSERT INTO audit_witness_record (payload, created_trace_id) VALUES (?, ?)",
                        "witness", traceIdSeen.get()
                );
                auditService.writeWithBusinessTransaction(auditEventFor(span));
            });
        } finally {
            span.end();
        }

        Integer witnessRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_witness_record WHERE created_trace_id = ?",
                Integer.class, traceIdSeen.get()
        );
        assertThat(witnessRows).isOne();
        Integer auditRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_log WHERE trace_id = ?",
                Integer.class, traceIdSeen.get()
        );
        assertThat(auditRows).isOne();
    }

    private AuditEvent auditEventFor(Span span) {
        return new AuditEvent(
                span.context().traceId(), span.context().spanId(), 42L, "[\"ADMIN\"]",
                "ADMIN_RESET_PASSWORD", "user", "42",
                AuditResult.SUCCESS, null, 17L,
                Instant.now()
        );
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import({CommonLogAutoConfiguration.class, CommonPersistenceAutoConfiguration.class})
    @ImportAutoConfiguration({
            OpenTelemetryTracingAutoConfiguration.class,
            OpenTelemetryAutoConfiguration.class
    })
    static class TestApplication {
        // Bean wiring intentionally minimal; auto-configuration provides Tracer, Current
        // TraceContext, JdbcTemplate, Flyway, JDBC transaction manager, and the
        // common-log beans via @AutoConfiguration. Common-persistence auto-configuration
        // brings MyBatis-Plus interceptors and an outbox dispatcher.
    }
}