package cn.heartisland.app;

import cn.heartisland.common.crypto.envelope.Aad;
import cn.heartisland.common.crypto.envelope.EnvelopeCryptoService;
import cn.heartisland.common.file.model.FilePurpose;
import cn.heartisland.common.file.model.FileUploadRequest;
import cn.heartisland.common.file.service.StoredFileService;
import cn.heartisland.common.redis.lock.DistributedLock;
import cn.heartisland.common.redis.ratelimit.RateLimitReason;
import cn.heartisland.common.redis.ratelimit.RateLimitResult;
import cn.heartisland.common.redis.ratelimit.RateLimiter;
import cn.heartisland.common.security.password.PasswordHasher;
import cn.heartisland.common.security.token.AccessTokenService;
import cn.heartisland.common.security.token.HeartIslandRoles;
import cn.heartisland.common.security.token.RefreshTokenService;
import cn.heartisland.common.security.token.ReauthTokenService;
import cn.heartisland.common.scheduling.service.ScheduledTaskExecutor;
import cn.heartisland.common.web.error.GlobalExceptionHandler;
import io.swagger.v3.oas.models.OpenAPI;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.net.URI;
import java.time.Duration;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DatabaseMetaData;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Application-level assembly evidence for B-01 + C-02R + C-03 + C-04 + C-05. The test boots a
 * real Spring Boot web context backed by Testcontainers MySQL and Redis so that
 * common-persistence, common-log, common-web, and common-redis are wired exactly as
 * plan.md section 5.10.4 requires. The health endpoint continues to surface the
 * application readiness signal.
 */
@Testcontainers
@AutoConfigureObservability
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "heart-island.storage-root=${java.io.tmpdir}/heart-island-test"
)
class HeartIslandApplicationTest {

    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4.5")
            .withDatabaseName("heart_island")
            .withUsername("heart_island")
            .withPassword("heart_island");

    @Container
    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS =
            new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private Tracer tracer;

    @Autowired
    private Propagator propagator;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private GlobalExceptionHandler globalExceptionHandler;

    @Autowired
    private OpenAPI openApi;

    @Autowired
    private RateLimiter rateLimiter;

    @Autowired
    private DistributedLock distributedLock;

    @Autowired
    private AccessTokenService accessTokenService;

    @Autowired
    private RefreshTokenService refreshTokenService;

    @Autowired
    private ReauthTokenService reauthTokenService;

    @Autowired
    private PasswordHasher passwordHasher;

    @Autowired
    private EnvelopeCryptoService envelopeCryptoService;

    @Autowired
    private StoredFileService storedFileService;

    @Autowired
    private ScheduledTaskExecutor scheduledTaskExecutor;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void healthEndpointReportsApplicationUp() {
        ResponseEntity<String> response = restTemplate.getForEntity(
                "http://localhost:" + port + "/api/actuator/health",
                String.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
        assertThat(response.getHeaders().getFirst("X-Trace-Id"))
                .matches("[0-9a-f]{32}")
                .isNotEqualTo("00000000000000000000000000000000");
    }

    @Test
    void commonLogAndCommonPersistenceBeansAreWired() {
        // Both OTel-backed Tracer and the JDBC-backed DataSource must be available;
        // if the auto-configuration ordering or conditional registration regresses, the
        // context bootstrap fails before reaching either assertion.
        assertThat(tracer).isNotNull();
        assertThat(dataSource).isNotNull();
        assertThat(globalExceptionHandler).isNotNull();
        assertThat(openApi.getComponents().getSchemas()).containsKeys("ApiResponse", "PageResponse");
        DatabaseMetaData meta;
        try (var cn = dataSource.getConnection()) {
            meta = cn.getMetaData();
            assertThat(meta.getDatabaseProductName()).isEqualTo("MySQL");
        } catch (Exception e) {
            throw new AssertionError("datasource not usable", e);
        }
        // Trace a fabricated span to prove the OTel bridge forges a real TraceContext.
        var span = tracer.nextSpan().name("assembly-probe").start();
        try (var ignored = tracer.withSpan(span)) {
            assertThat(span.context().traceId()).hasSize(32).matches("[0-9a-f]{32}");
        } finally {
            span.end();
        }
    }

    @Test
    void commonRedisBeansAreWiredAndFunctional() {
        // The application must wire the rate-limiter and distributed-lock beans from common-redis
        // (plan §5.10.3 — key Bean existence at the assembly level). A real Redis ping is
        // exercised against an application-scoped key so a regression in the auto-configuration
        // or in the Lua wiring surfaces here.
        assertThat(rateLimiter).isNotNull();
        assertThat(distributedLock).isNotNull();

        RateLimitResult result = rateLimiter.tryAcquire("assembly:probe", 1, Duration.ofSeconds(60));
        assertThat(result.allowed()).isTrue();
        assertThat(result.reason()).isEqualTo(RateLimitReason.ALLOWED);
    }

    @Test
    void commonSecurityBeansAreWiredAndFunctional() {
        // Plan §5.10.3: key Bean existence at the assembly level. The security auto-configuration
        // must wire AccessTokenService, RefreshTokenService, ReauthTokenService and PasswordHasher.
        // Issuing and verifying a real Access JWT also exercises the JJWT wiring end-to-end.
        assertThat(accessTokenService).isNotNull();
        assertThat(refreshTokenService).isNotNull();
        assertThat(reauthTokenService).isNotNull();
        assertThat(passwordHasher).isNotNull();

        var issued = accessTokenService.issue(1L, java.util.Set.of(HeartIslandRoles.USER), 1L);
        assertThat(issued.token()).isNotBlank();
        var claims = accessTokenService.verify(issued.token(), 1L);
        assertThat(claims.userId()).isEqualTo(1L);
        assertThat(claims.roles()).contains(HeartIslandRoles.USER);

        String hashed = passwordHasher.hash("assembly-probe-pw");
        assertThat(passwordHasher.matches("assembly-probe-pw", hashed)).isTrue();
        assertThat(passwordHasher.matches("wrong", hashed)).isFalse();
    }

    @Test
    void commonCryptoBeansAreWiredAndFunctional() {
        // Plan §5.10.3: key Bean existence at the assembly level. The crypto auto-configuration
        // must wire EnvelopeCryptoService with an AAD-bound AES-256-GCM round trip. The
        // default MasterKeyProvider builds a dev key when heart-island.crypto.keys is empty.
        assertThat(envelopeCryptoService).isNotNull();

        byte[] plaintext = "装配-加密-探针-明文".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Aad aad = new Aad("assembly-probe", 1L, "field-purpose-probe");
        byte[] packed = envelopeCryptoService.packEnvelope(envelopeCryptoService.encrypt(plaintext, aad));
        byte[] decrypted = envelopeCryptoService.decryptPacked(packed, aad);
        assertThat(decrypted).isEqualTo(plaintext);
    }

    @Test
    void commonFileBeansAreWiredAndFunctional() {
        // Plan §5.10.3: key Bean existence at the assembly level. common-file must wire
        // local storage, validation, metadata persistence and active-file reading.
        assertThat(storedFileService).isNotNull();

        byte[] png = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};
        var pending = storedFileService.uploadTemporary(
                new FileUploadRequest(1L, FilePurpose.POST_IMAGE, "assembly.png", "image/png", png));
        var active = storedFileService.activate(pending.id());
        assertThat(active.storageKey()).startsWith("post_image/" + pending.id() + "/");
        assertThat(storedFileService.open(pending.id(), 1L).content()).isEqualTo(png);
    }

    @Test
    void commonSchedulingBeansAreWired() {
        // Plan §5.10.3: key Bean existence at the assembly level. Concrete business tasks are
        // registered later, but the common executor and scheduled_task_run migration must be present.
        assertThat(scheduledTaskExecutor).isNotNull();
    }

    @Test
    void commonModuleMigrationsAreVisibleOnEmptyDatabase() {
        // Plan §5.10.4: every module with Flyway scripts must be discoverable from the assembled app.
        var versions = jdbcTemplate.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success = 1 ORDER BY installed_rank",
                String.class
        );
        assertThat(versions).contains(
                "20260721090000",
                "20260721090200",
                "20260721120000",
                "20260722162000",
                "20260722170000"
        );

        var outboxColumns = jdbcTemplate.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'outbox_event'",
                String.class
        );
        assertThat(outboxColumns).contains(
                "event_id", "schema_version", "occurred_at", "locked_by", "locked_at",
                "max_attempts", "next_attempt_at", "last_error_trace_id"
        );

        var auditColumns = jdbcTemplate.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'audit_log'",
                String.class
        );
        assertThat(auditColumns).contains(
                "id", "trace_id", "actor_id", "action", "resource_type", "resource_id", "occurred_at"
        );

        var fileColumns = jdbcTemplate.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'stored_file'",
                String.class
        );
        assertThat(fileColumns).contains(
                "id", "storage_key", "status", "is_encrypted", "key_version", "content_aad"
        );

        var taskRunColumns = jdbcTemplate.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'scheduled_task_run'",
                String.class
        );
        assertThat(taskRunColumns).contains(
                "run_id", "task_id", "trigger_type", "status", "processed_count",
                "trace_id", "last_error_code", "started_at", "finished_at"
        );
    }

    @Test
    void validW3cParentIsContinuedAndMalformedParentIsReplaced() throws Exception {
        String incomingTraceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        String traceparent = "00-" + incomingTraceId + "-00f067aa0ba902b7-01";
        var extractedSpan = propagator.extract(
                Map.of("traceparent", traceparent),
                (carrier, key) -> carrier.get(key)
        ).name("propagation-probe").start();
        try {
            assertThat(extractedSpan.context().traceId()).isEqualTo(incomingTraceId);
        } finally {
            extractedSpan.end();
        }

        HttpClient rawClient = HttpClient.newHttpClient();
        URI healthUri = URI.create("http://localhost:" + port + "/api/actuator/health");

        // TestRestTemplate is observed and replaces traceparent with its own client span.
        // A raw client proves what the server does with the exact header sent on the wire.
        HttpResponse<String> continued = rawClient.send(
                HttpRequest.newBuilder(healthUri)
                        .header("traceparent", traceparent)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(continued.headers().firstValue("X-Trace-Id")).contains(incomingTraceId);

        HttpResponse<String> replaced = rawClient.send(
                HttpRequest.newBuilder(healthUri)
                        .header("traceparent", "00-00000000000000000000000000000000-0000000000000000-01")
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(replaced.headers().firstValue("X-Trace-Id")).hasValueSatisfying(traceId ->
                assertThat(traceId)
                .matches("[0-9a-f]{32}")
                .isNotEqualTo("00000000000000000000000000000000")
        );
    }
}
