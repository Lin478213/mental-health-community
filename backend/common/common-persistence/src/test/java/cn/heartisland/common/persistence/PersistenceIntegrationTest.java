package cn.heartisland.common.persistence;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.persistence.audit.AuditActorProvider;
import cn.heartisland.common.persistence.audit.TraceAuditMetaObjectHandler;
import cn.heartisland.common.persistence.config.CommonPersistenceAutoConfiguration;
import cn.heartisland.common.persistence.fixture.TestRecord;
import cn.heartisland.common.persistence.fixture.TestRecordMapper;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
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
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest(classes = PersistenceIntegrationTest.TestApplication.class)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PersistenceIntegrationTest {
    private static final TraceId INSERT_TRACE = TraceId.of("11111111111111111111111111111111");
    private static final TraceId UPDATE_TRACE = TraceId.of("22222222222222222222222222222222");

    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4.5")
            .withDatabaseName("heart_island_test")
            .withUsername("heart_island")
            .withPassword("heart_island_test");

    @Autowired
    private TestRecordMapper mapper;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private MutableTraceContext traceContext;
    @Autowired
    private HikariDataSource dataSource;

    @BeforeEach
    void cleanDatabase() {
        jdbc.update("DELETE FROM outbox_event");
        jdbc.update("DELETE FROM test_auditable_record");
        traceContext.set(INSERT_TRACE);
    }

    @AfterAll
    void closeConnectionsBeforeContainerStops() {
        dataSource.close();
    }

    @Test
    void fillsAuditFieldsUpdatesTraceAndFiltersLogicalDeletes() {
        TestRecord record = new TestRecord("before");
        assertThat(mapper.insert(record)).isEqualTo(1);

        TestRecord inserted = mapper.selectById(record.getId());
        assertThat(inserted.getCreatedBy()).isEqualTo(42L);
        assertThat(inserted.getCreatedTraceId()).isEqualTo(INSERT_TRACE.value());
        assertThat(inserted.getUpdatedTraceId()).isEqualTo(INSERT_TRACE.value());
        assertThat(inserted.getDeleted()).isFalse();
        assertThat(inserted.getVersion()).isZero();

        traceContext.set(UPDATE_TRACE);
        inserted.setContent("after");
        assertThat(mapper.updateById(inserted)).isEqualTo(1);
        TestRecord updated = mapper.selectById(record.getId());
        assertThat(updated.getUpdatedTraceId()).isEqualTo(UPDATE_TRACE.value());
        assertThat(updated.getVersion()).isEqualTo(1L);

        assertThat(mapper.deleteById(record.getId())).isEqualTo(1);
        assertThat(mapper.selectById(record.getId())).isNull();
        Integer storedRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM test_auditable_record WHERE id = ? AND deleted = TRUE",
                Integer.class,
                record.getId()
        );
        assertThat(storedRows).isEqualTo(1);
    }

    @Test
    void commitsOrRollsBackBusinessRecordAndOutboxTogether() {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            TestRecord record = new TestRecord("rolled back");
            mapper.insert(record);
            insertOutbox("rollback-event", record.getId());
            throw new IllegalStateException("force rollback");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(count("test_auditable_record")).isZero();
        assertThat(count("outbox_event")).isZero();

        transaction.executeWithoutResult(status -> {
            TestRecord record = new TestRecord("committed");
            mapper.insert(record);
            insertOutbox("commit-event", record.getId());
        });

        assertThat(count("test_auditable_record")).isEqualTo(1);
        assertThat(count("outbox_event")).isEqualTo(1);
    }

    private void insertOutbox(String eventKey, Long aggregateId) {
        jdbc.update("""
                INSERT INTO outbox_event (
                    event_id, event_key, event_type, aggregate_type, aggregate_id,
                    payload_json, traceparent, next_attempt_at, created_at
                ) VALUES (?, ?, ?, ?, ?, JSON_OBJECT(), ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """,
                UUID.randomUUID().toString(), eventKey, "TEST_RECORD_CREATED", "test-record",
                aggregateId.toString(), "00-" + traceContext.currentTraceId().orElseThrow().value()
                        + "-0123456789abcdef-01"
        );
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import(CommonPersistenceAutoConfiguration.class)
    @MapperScan("cn.heartisland.common.persistence.fixture")
    static class TestApplication {
        @Bean
        MutableTraceContext traceContext() {
            return new MutableTraceContext();
        }

        @Bean
        AuditActorProvider auditActorProvider() {
            return () -> OptionalLong.of(42L);
        }

        @Bean
        Clock auditClock() {
            return Clock.fixed(Instant.parse("2026-07-21T09:00:00Z"), ZoneOffset.UTC);
        }

        @Bean
        MetaObjectHandler metaObjectHandler(
                TraceContextView traceContext,
                AuditActorProvider actorProvider,
                Clock auditClock
        ) {
            return new TraceAuditMetaObjectHandler(traceContext, actorProvider, auditClock);
        }
    }

    static final class MutableTraceContext implements TraceContextView {
        private final AtomicReference<TraceId> current = new AtomicReference<>();

        void set(TraceId traceId) {
            current.set(traceId);
        }

        @Override
        public Optional<TraceId> currentTraceId() {
            return Optional.ofNullable(current.get());
        }
    }
}
