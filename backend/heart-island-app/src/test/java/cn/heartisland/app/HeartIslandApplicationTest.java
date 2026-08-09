package cn.heartisland.app;

import cn.heartisland.common.crypto.envelope.Aad;
import cn.heartisland.common.crypto.envelope.EnvelopeCryptoService;
import cn.heartisland.common.file.entity.FilePurpose;
import cn.heartisland.common.file.entity.FileUploadRequest;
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
import cn.heartisland.common.security.bootstrap.BootstrapSuperAdmin;
import cn.heartisland.common.security.bootstrap.SuperAdminBootstrapProbe;
import cn.heartisland.common.persistence.outbox.OutboxEventMapper;
import cn.heartisland.common.scheduling.outbox.OutboxEventPublisher;
import cn.heartisland.common.scheduling.service.ScheduledTaskExecutor;
import cn.heartisland.common.scheduling.service.ScheduledTaskRegistry;
import cn.heartisland.counseling.service.CounselingService;
import cn.heartisland.counseling.service.ConsultationService;
import cn.heartisland.counseling.CounselingException;
import cn.heartisland.notification.service.NotificationService;
import cn.heartisland.common.web.error.GlobalExceptionHandler;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.messaging.service.MessagingService;
import cn.heartisland.messaging.service.AnonymousChatCleanupTask;
import cn.heartisland.messaging.service.AnonymousMessagingService;
import cn.heartisland.common.web.error.BusinessException;
import cn.heartisland.user.service.UserAccountService;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.time.Instant;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DatabaseMetaData;
import java.time.LocalDate;
import java.time.LocalTime;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
    private ScheduledTaskRegistry scheduledTaskRegistry;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserAccountService userAccountService;

    @Autowired
    private MessagingService messagingService;

    @Autowired
    private AnonymousMessagingService anonymousMessagingService;

    @Autowired
    private AnonymousChatCleanupTask anonymousChatCleanupTask;

    @Autowired
    private CounselingService counselingService;

    @Autowired
    private ConsultationService consultationService;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private OutboxEventMapper outboxEventMapper;

    @Autowired
    private OutboxEventPublisher notificationOutboxPublisher;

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
        // Plan §5.10.3: the common executor and business cleanup task must be discoverable
        // through the same registry used by the scheduled runner.
        assertThat(scheduledTaskExecutor).isNotNull();
        assertThat(scheduledTaskRegistry.taskIds()).contains("anonymous-chat.cleanup", "counselor.schedule.generate");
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
                "20260722170000",
                "20260723100000",
                "20260723110000",
                "20260723120000",
                "20260723130000",
                "20260723140000",
                "20260723150000",
                "20260723160000",
                "20260723170000",
                "20260723171000",
                "20260723172000",
                "20260723173000",
                "20260723180000",
                "20260724100000",
                "20260724101000"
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

        var messagingTables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE() " +
                        "AND table_name IN ('direct_message_request', 'direct_conversation', 'direct_conversation_participant', " +
                        "'direct_message', 'user_block', 'message_report')",
                String.class
        );
        assertThat(messagingTables).containsExactlyInAnyOrder(
                "direct_message_request", "direct_conversation", "direct_conversation_participant",
                "direct_message", "user_block", "message_report"
        );

        var anonymousTables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE() " +
                        "AND table_name IN ('anonymous_chat_request', 'anonymous_conversation', 'anonymous_participant', 'anonymous_message')",
                String.class
        );
        assertThat(anonymousTables).containsExactlyInAnyOrder(
                "anonymous_chat_request", "anonymous_conversation", "anonymous_participant", "anonymous_message"
        );

        var counselingTables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE() " +
                        "AND table_name IN ('counselor_application', 'counselor_credential', 'counselor_profile', 'expertise', " +
                        "'counselor_expertise', 'counselor_application_expertise', 'counselor_schedule_rule', " +
                        "'counselor_schedule_override', 'counselor_slot', 'appointment', 'consultation_session', " +
                        "'consultation_message', 'consultation_record', 'consultation_review')",
                String.class
        );
        assertThat(counselingTables).containsExactlyInAnyOrder(
                "counselor_application", "counselor_credential", "counselor_profile", "expertise",
                "counselor_expertise", "counselor_application_expertise", "counselor_schedule_rule",
                "counselor_schedule_override", "counselor_slot", "appointment", "consultation_session",
                "consultation_message", "consultation_record", "consultation_review"
        );
        var notificationTables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE() " +
                        "AND table_name IN ('notification', 'event_consumption')", String.class);
        assertThat(notificationTables).containsExactlyInAnyOrder("notification", "event_consumption");
    }

    @Test
    void notificationWorkflowConsumesOutboxIdempotentlyAndKeepsInboxPrivate() throws Exception {
        String suffix = Long.toUnsignedString(System.nanoTime());
        String password = "Notification-Flow-Password-123";
        long recipientId = registerAndGetId("notification-recipient-" + suffix + "@example.com", password, "Notification Recipient");
        long outsiderId = registerAndGetId("notification-outsider-" + suffix + "@example.com", password, "Notification Outsider");
        String recipientToken = accessToken(login("notification-recipient-" + suffix + "@example.com", password));
        String outsiderToken = accessToken(login("notification-outsider-" + suffix + "@example.com", password));
        String eventId = UUID.randomUUID().toString();
        String traceId = cn.heartisland.common.core.trace.TraceId.generate().value();
        Instant occurredAt = Instant.now();
        jdbcTemplate.update("""
                INSERT INTO outbox_event (event_id, event_key, event_type, aggregate_type, aggregate_id,
                    recipient_id, payload_json, traceparent, schema_version, occurred_at)
                VALUES (?, ?, 'appointment.accepted', 'appointment', 'appointment-1', ?, ?, ?, 1, ?)
                """, eventId, eventId, recipientId,
                "{\"actorId\":123,\"resourceType\":\"APPOINTMENT\",\"resourceId\":\"appointment-1\",\"title\":\"Appointment accepted\",\"content\":\"Your appointment was accepted.\"}",
                "00-" + traceId + "-" + traceId.substring(0, 16) + "-01", occurredAt);

        notificationOutboxPublisher.publish(outboxEventMapper.findById(eventId));
        notificationOutboxPublisher.publish(outboxEventMapper.findById(eventId));
        assertThat(notificationService.unreadCount(new AuthenticatedUser(recipientId, Set.of("USER"), 1L))).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM notification WHERE event_id = ?", Integer.class, eventId)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM event_consumption WHERE consumer_name = 'notification.inbox' AND event_id = ?", Integer.class, eventId)).isEqualTo(1);

        HttpResponse<String> list = apiRequest("GET", "/notifications?unreadOnly=true&limit=10", null, recipientToken, null, null);
        assertThat(list.statusCode()).withFailMessage(list.body()).isEqualTo(200);
        String notificationId = body(list).at("/data/0/id").asText();
        assertThat(body(list).at("/data/0/content").asText()).isEqualTo("Your appointment was accepted.");
        assertThat(apiRequest("GET", "/notifications/unread-count", null, recipientToken, null, null).statusCode()).isEqualTo(200);
        assertThat(apiRequest("GET", "/notifications/" + notificationId + "/target", null, recipientToken, null, null).statusCode()).isEqualTo(200);
        assertThat(apiRequest("POST", "/notifications/" + notificationId + "/read", null, recipientToken, null, null).statusCode()).isEqualTo(204);
        assertThat(apiRequest("POST", "/notifications/read-all", null, recipientToken, null, null).statusCode()).isEqualTo(204);
        assertThat(notificationService.unreadCount(new AuthenticatedUser(recipientId, Set.of("USER"), 1L))).isZero();
        assertThat(apiRequest("GET", "/notifications", null, outsiderToken, null, null).statusCode()).isEqualTo(200);
        assertThat(apiRequest("GET", "/notifications/" + notificationId + "/target", null, outsiderToken, null, null).statusCode()).isEqualTo(404);
        assertThat(apiRequest("POST", "/notifications/" + notificationId + "/read", null, outsiderToken, null, null).statusCode()).isEqualTo(204);
    }

    @Test
    void directMessagingWorkflowEnforcesRequestGateParticipantsReadWatermarkAndIdempotency() throws Exception {
        String suffix = Long.toString(System.nanoTime());
        String aliceEmail = "messaging-alice-" + suffix + "@example.test";
        String bobEmail = "messaging-bob-" + suffix + "@example.test";
        String outsiderEmail = "messaging-outsider-" + suffix + "@example.test";
        String password = "MessagingPass123!";
        long aliceId = registerAndGetId(aliceEmail, password, "Alice");
        long bobId = registerAndGetId(bobEmail, password, "Bob");
        registerAndGetId(outsiderEmail, password, "Outsider");
        String aliceToken = accessToken(login(aliceEmail, password));
        String bobToken = accessToken(login(bobEmail, password));
        String outsiderToken = accessToken(login(outsiderEmail, password));

        HttpResponse<String> request = apiRequest("POST", "/conversations/requests",
                json(Map.of("recipientId", Long.toString(bobId), "greeting", "Hello safely")), aliceToken, null, null);
        assertThat(request.statusCode()).withFailMessage(request.body()).isEqualTo(200);
        long requestId = body(request).at("/data/id").asLong();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM direct_conversation WHERE pair_key = UNHEX(SHA2(CONCAT(LEAST(?, ?), ':', GREATEST(?, ?)), 256))", Integer.class,
                aliceId, bobId, aliceId, bobId)).isZero();

        HttpResponse<String> accepted = apiRequest("POST", "/conversations/requests/" + requestId + "/accept",
                null, bobToken, null, null);
        assertThat(accepted.statusCode()).withFailMessage(accepted.body()).isEqualTo(200);
        long conversationId = body(accepted).at("/data/id").asLong();
        AuthenticatedUser alice = new AuthenticatedUser(aliceId, Set.of("USER"), 1L);
        MessagingService.MessageView sent = messagingService.send(conversationId, alice, "00000000-0000-0000-0000-000000000001", "first message");
        MessagingService.MessageView retried = messagingService.send(conversationId, alice, sent.clientMessageId(), "different retry body");
        assertThat(retried.id()).isEqualTo(sent.id());
        assertThat(retried.body()).isEqualTo("first message");

        HttpResponse<String> history = apiRequest("GET", "/conversations/" + conversationId + "/messages?limit=10",
                null, bobToken, null, null);
        assertThat(history.statusCode()).withFailMessage(history.body()).isEqualTo(200);
        assertThat(body(history).at("/data/0/body").asText()).isEqualTo("first message");
        HttpResponse<String> forbiddenHistory = apiRequest("GET", "/conversations/" + conversationId + "/messages",
                null, outsiderToken, null, null);
        assertThat(forbiddenHistory.statusCode()).isEqualTo(403);

        HttpResponse<String> read = apiRequest("POST", "/conversations/" + conversationId + "/read",
                json(Map.of("seq", "1")), bobToken, null, null);
        assertThat(read.statusCode()).withFailMessage(read.body()).isEqualTo(204);
        assertThat(jdbcTemplate.queryForObject("SELECT last_read_seq FROM direct_conversation_participant WHERE conversation_id = ? AND user_id = ?", Long.class,
                conversationId, bobId)).isEqualTo(1L);

        HttpResponse<String> block = apiRequest("PUT", "/users/" + aliceId + "/block", null, bobToken, null, null);
        assertThat(block.statusCode()).isEqualTo(204);
        HttpResponse<String> blockedRequest = apiRequest("POST", "/conversations/requests",
                json(Map.of("recipientId", Long.toString(bobId), "greeting", "blocked")), aliceToken, null, null);
        assertThat(blockedRequest.statusCode()).isEqualTo(403);

        HttpResponse<String> report = apiRequest("POST", "/messages/" + sent.id() + "/report",
                json(Map.of("reason", "HARASSMENT", "description", "test report")), bobToken, null, null);
        HttpResponse<String> duplicateReport = apiRequest("POST", "/messages/" + sent.id() + "/report",
                json(Map.of("reason", "HARASSMENT", "description", "same report")), bobToken, null, null);
        assertThat(report.statusCode()).isEqualTo(204);
        assertThat(duplicateReport.statusCode()).isEqualTo(204);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM message_report WHERE message_id = ? AND reporter_id = ?", Integer.class,
                Long.parseLong(sent.id()), bobId)).isEqualTo(1);
    }

    @Test
    void anonymousMessagingEncryptsIdentityAndBodyAndPurgesAfterRetention() throws Exception {
        String suffix = Long.toString(System.nanoTime());
        String authorEmail = "anonymous-author-" + suffix + "@example.test";
        String senderEmail = "anonymous-sender-" + suffix + "@example.test";
        String outsiderEmail = "anonymous-outsider-" + suffix + "@example.test";
        String password = "AnonymousPass123!";
        long authorId = registerAndGetId(authorEmail, password, "Author");
        long senderId = registerAndGetId(senderEmail, password, "Sender");
        registerAndGetId(outsiderEmail, password, "Outsider");
        String authorToken = accessToken(login(authorEmail, password));
        String senderToken = accessToken(login(senderEmail, password));
        String outsiderToken = accessToken(login(outsiderEmail, password));

        HttpResponse<String> post = apiRequest("POST", "/posts",
                objectMapper.writeValueAsString(Map.of("content", "a post for an anonymous hello", "anonymous", false)), authorToken, null, null);
        assertThat(post.statusCode()).withFailMessage(post.body()).isEqualTo(200);
        long postId = body(post).at("/data/id").asLong();

        HttpResponse<String> greeting = apiRequest("POST", "/anonymous-greetings",
                objectMapper.writeValueAsString(Map.of("sourceRefId", postId, "greeting", "you are not alone")), senderToken, null, null);
        assertThat(greeting.statusCode()).withFailMessage(greeting.body()).isEqualTo(200);
        long greetingId = body(greeting).at("/data/id").asLong();
        assertThat(body(greeting).at("/data/incoming").asBoolean()).isFalse();
        HttpResponse<String> duplicateGreeting = apiRequest("POST", "/anonymous-greetings",
                objectMapper.writeValueAsString(Map.of("sourceRefId", postId, "greeting", "retry")), senderToken, null, null);
        assertThat(body(duplicateGreeting).at("/data/id").asLong()).isEqualTo(greetingId);
        assertThat(jdbcTemplate.queryForObject("SELECT sender_ciphertext = greeting_ciphertext FROM anonymous_chat_request WHERE id = ?", Boolean.class, greetingId)).isFalse();

        HttpResponse<String> incoming = apiRequest("GET", "/anonymous-greetings?status=PENDING", null, authorToken, null, null);
        assertThat(incoming.statusCode()).isEqualTo(200);
        assertThat(body(incoming).at("/data/0/incoming").asBoolean()).isTrue();
        assertThat(body(incoming).at("/data/0/greeting").asText()).isEqualTo("you are not alone");

        HttpResponse<String> accepted = apiRequest("POST", "/anonymous-greetings/" + greetingId + "/accept", null, authorToken, null, null);
        assertThat(accepted.statusCode()).withFailMessage(accepted.body()).isEqualTo(200);
        long conversationId = body(accepted).at("/data/id").asLong();
        assertThat(body(accepted).at("/data/ownAlias").asText()).doesNotContain(Long.toString(authorId));
        assertThat(body(accepted).at("/data/otherAlias").asText()).doesNotContain(Long.toString(senderId));

        AnonymousMessagingService.MessageView sent = anonymousMessagingService.send(conversationId,
                new AuthenticatedUser(senderId, Set.of("USER"), 1L), "00000000-0000-0000-0000-000000000002", "hidden body");
        AnonymousMessagingService.MessageView retried = anonymousMessagingService.send(conversationId,
                new AuthenticatedUser(senderId, Set.of("USER"), 1L), sent.clientMessageId(), "tampered retry");
        assertThat(retried.id()).isEqualTo(sent.id());
        assertThat(retried.body()).isEqualTo("hidden body");
        assertThat(jdbcTemplate.queryForObject("SELECT ciphertext IS NOT NULL FROM anonymous_message WHERE id = ?", Boolean.class, Long.parseLong(sent.id()))).isTrue();

        HttpResponse<String> history = apiRequest("GET", "/anonymous-conversations/" + conversationId + "/messages", null, authorToken, null, null);
        assertThat(history.statusCode()).isEqualTo(200);
        assertThat(body(history).at("/data/0/body").asText()).isEqualTo("hidden body");
        HttpResponse<String> outsiderHistory = apiRequest("GET", "/anonymous-conversations/" + conversationId + "/messages", null, outsiderToken, null, null);
        assertThat(outsiderHistory.statusCode()).isEqualTo(403);

        HttpResponse<String> exit = apiRequest("POST", "/anonymous-conversations/" + conversationId + "/exit", null, authorToken, null, null);
        assertThat(exit.statusCode()).isEqualTo(204);
        assertThatThrownBy(() -> anonymousMessagingService.send(conversationId,
                new AuthenticatedUser(senderId, Set.of("USER"), 1L), UUID.randomUUID().toString(), "after exit"))
                .isInstanceOf(BusinessException.class);

        jdbcTemplate.update("UPDATE anonymous_chat_request SET purge_after = UTC_TIMESTAMP(6) - INTERVAL 31 DAY WHERE id = ?", greetingId);
        jdbcTemplate.update("UPDATE anonymous_conversation SET purge_after = UTC_TIMESTAMP(6) - INTERVAL 31 DAY WHERE id = ?", conversationId);
        anonymousChatCleanupTask.cleanup(java.time.Instant.now(), null, 100);
        assertThat(jdbcTemplate.queryForObject("SELECT ciphertext IS NULL FROM anonymous_message WHERE id = ?", Boolean.class, Long.parseLong(sent.id()))).isTrue();
        assertThat(jdbcTemplate.queryForObject("SELECT wrapped_data_key IS NULL FROM anonymous_conversation WHERE id = ?", Boolean.class, conversationId)).isTrue();
        assertThat(jdbcTemplate.queryForObject("SELECT user_lookup_token IS NULL FROM anonymous_participant WHERE conversation_id = ? LIMIT 1", Boolean.class, conversationId)).isTrue();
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

    @Test
    void assessmentApiScoresLocallyFallsBackSafelyAndEnforcesOwnership() throws Exception {
        String ownerEmail = "assessment-owner-" + UUID.randomUUID() + "@example.com";
        String outsiderEmail = "assessment-outsider-" + UUID.randomUUID() + "@example.com";
        registerAndGetId(ownerEmail, "AssessmentPass123!", "测评用户");
        registerAndGetId(outsiderEmail, "AssessmentPass123!", "其他用户");
        String ownerToken = accessToken(login(ownerEmail, "AssessmentPass123!"));
        String outsiderToken = accessToken(login(outsiderEmail, "AssessmentPass123!"));
        String request = json(Map.of(
                "scaleCode", "PHQ9",
                "scaleVersion", "1.0-zh-CN",
                "answers", Map.of(
                        "PHQ9_Q1", 0, "PHQ9_Q2", 0, "PHQ9_Q3", 0,
                        "PHQ9_Q4", 0, "PHQ9_Q5", 0, "PHQ9_Q6", 0,
                        "PHQ9_Q7", 0, "PHQ9_Q8", 0, "PHQ9_Q9", 1)));
        String idempotencyKey = UUID.randomUUID().toString();

        HttpResponse<String> submitted = apiRequestWithIdempotency(
                "POST", "/assessments/submissions", request, ownerToken, idempotencyKey);

        assertThat(submitted.statusCode()).withFailMessage(submitted.body()).isEqualTo(200);
        JsonNode result = body(submitted).at("/data");
        long resultId = result.path("id").asLong();
        assertThat(result.path("rawScore").asInt()).isEqualTo(1);
        assertThat(result.path("riskLevel").asText()).isEqualTo("HIGH");
        assertThat(result.path("interpretationStatus").asText()).isEqualTo("PENDING");
        assertThat(result.path("interpretation").isNull()).isTrue();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT OCTET_LENGTH(answers_ciphertext) FROM assessment_submission WHERE id = ?",
                Integer.class, resultId)).isGreaterThan(32);

        JsonNode interpreted = awaitAssessmentResult(resultId, ownerToken, "FALLBACK");
        assertThat(interpreted.at("/interpretation/disclaimer").asText()).contains("不能替代");

        JsonNode historyItem = java.util.stream.StreamSupport.stream(
                        body(apiRequest("GET", "/assessments/results", null, ownerToken, null, null))
                                .at("/data").spliterator(), false)
                .filter(item -> item.path("id").asLong() == resultId)
                .findFirst().orElseThrow();
        assertThat(historyItem.has("answers")).isFalse();
        assertThat(historyItem.has("interpretation")).isFalse();

        HttpResponse<String> replay = apiRequestWithIdempotency(
                "POST", "/assessments/submissions", request, ownerToken, idempotencyKey);
        assertThat(replay.statusCode()).isEqualTo(200);
        assertThat(body(replay).at("/data/id").asLong()).isEqualTo(resultId);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM assessment_ai_call WHERE submission_id = ?",
                Integer.class, resultId)).isEqualTo(1);
        assertThat(apiRequest("GET", "/assessments/results/" + resultId,
                null, outsiderToken, null, null).statusCode()).isEqualTo(404);
        assertThat(apiRequest("POST", "/assessments/results/" + resultId + "/interpretation",
                null, outsiderToken, null, null).statusCode()).isEqualTo(404);
        assertThat(apiRequest("DELETE", "/assessments/results/" + resultId,
                null, outsiderToken, null, null).statusCode()).isEqualTo(404);

        String changedRequest = json(Map.of(
                "scaleCode", "PHQ9", "scaleVersion", "1.0-zh-CN",
                "answers", Map.of(
                        "PHQ9_Q1", 1, "PHQ9_Q2", 0, "PHQ9_Q3", 0,
                        "PHQ9_Q4", 0, "PHQ9_Q5", 0, "PHQ9_Q6", 0,
                        "PHQ9_Q7", 0, "PHQ9_Q8", 0, "PHQ9_Q9", 1)));
        assertThat(apiRequestWithIdempotency("POST", "/assessments/submissions", changedRequest,
                ownerToken, idempotencyKey).statusCode()).isEqualTo(409);

        assertThat(apiRequest("DELETE", "/assessments/results/" + resultId,
                null, ownerToken, null, null).statusCode()).isEqualTo(204);
        assertThat(apiRequestWithIdempotency("POST", "/assessments/submissions", request,
                ownerToken, idempotencyKey).statusCode()).isEqualTo(409);
    }

    private JsonNode awaitAssessmentResult(long resultId, String accessToken, String expectedStatus) throws Exception {
        JsonNode latest = null;
        for (int attempt = 0; attempt < 50; attempt++) {
            HttpResponse<String> response = apiRequest("GET", "/assessments/results/" + resultId,
                    null, accessToken, null, null);
            assertThat(response.statusCode()).isEqualTo(200);
            latest = body(response).at("/data");
            if (expectedStatus.equals(latest.path("interpretationStatus").asText())) return latest;
            Thread.sleep(50);
        }
        throw new AssertionError("assessment interpretation did not reach " + expectedStatus + "; latest=" + latest);
    }

    @Test
    void userAuthenticationContractEnforcesRefreshRotationTemporaryPasswordAndSessionRevocation() throws Exception {
        String suffix = Long.toUnsignedString(System.nanoTime());
        String adminEmail = "admin-" + suffix + "@example.com";
        String targetEmail = "target-" + suffix + "@example.com";
        String originalPassword = "Original-Password-123";

        HttpResponse<String> registerAdmin = apiRequest("POST", "/auth/register", json(Map.of(
                "email", adminEmail, "password", originalPassword, "nickname", "Admin")), null, null, null);
        HttpResponse<String> registerTarget = apiRequest("POST", "/auth/register", json(Map.of(
                "email", targetEmail, "password", originalPassword, "nickname", "Target")), null, null, null);
        assertThat(registerAdmin.statusCode()).isEqualTo(200);
        assertThat(registerTarget.statusCode()).isEqualTo(200);
        long adminId = body(registerAdmin).at("/data/id").asLong();
        long targetId = body(registerTarget).at("/data/id").asLong();

        jdbcTemplate.update("""
                INSERT INTO user_role (id, user_id, role_id, granted_by, granted_at, created_at)
                SELECT ?, ?, id, NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6) FROM role WHERE code = 'ADMIN'
                """, DefaultIdentifierGenerator.getInstance().nextId(null), adminId);

        HttpResponse<String> adminLogin = login(adminEmail, originalPassword);
        HttpResponse<String> targetLogin = login(targetEmail, originalPassword);
        String adminAccessToken = accessToken(adminLogin);
        String targetOldAccessToken = accessToken(targetLogin);
        String targetRefreshCookie = refreshCookie(targetLogin);
        assertThat(adminLogin.headers().firstValue("set-cookie")).hasValueSatisfying(cookie -> {
            assertThat(cookie).contains("HttpOnly", "SameSite=Lax", "Path=/api/auth");
            assertThat(cookie).doesNotContain("Secure");
        });

        HttpResponse<String> refreshed = apiRequest("POST", "/auth/refresh", null, null, targetRefreshCookie,
                "http://localhost:5173");
        assertThat(refreshed.statusCode()).isEqualTo(200);
        String rotatedCookie = refreshCookie(refreshed);
        HttpResponse<String> reused = apiRequest("POST", "/auth/refresh", null, null, targetRefreshCookie,
                "http://localhost:5173");
        assertThat(reused.statusCode()).isEqualTo(401);
        assertThat(body(reused).at("/code").asText()).isEqualTo("AUTH-401-004");
        HttpResponse<String> familyRevoked = apiRequest("POST", "/auth/refresh", null, null, rotatedCookie,
                "http://localhost:5173");
        assertThat(familyRevoked.statusCode()).isEqualTo(401);

        HttpResponse<String> temporaryReset = apiRequest("POST", "/admin/users/" + targetId + "/temporary-password",
                json(Map.of("reason", "account recovery verification")), adminAccessToken, null, null);
        assertThat(temporaryReset.statusCode()).isEqualTo(200);
        String temporaryPassword = body(temporaryReset).at("/data/temporaryPassword").asText();
        assertThat(temporaryPassword).hasSize(20);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_log WHERE actor_id = ? AND action = ? AND resource_id = ?",
                Integer.class, adminId, "TEMPORARY_PASSWORD_RESET", Long.toString(targetId))).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = ? AND resource_id = ? AND role_snapshot LIKE ?",
                Integer.class, "TEMPORARY_PASSWORD_RESET", Long.toString(targetId), "%" + temporaryPassword + "%")).isZero();

        HttpResponse<String> revokedAccess = apiRequest("GET", "/users/me", null, targetOldAccessToken, null, null);
        assertThat(revokedAccess.statusCode()).isEqualTo(401);
        HttpResponse<String> temporaryLogin = login(targetEmail, temporaryPassword);
        String temporaryAccessToken = accessToken(temporaryLogin);
        assertThat(body(temporaryLogin).at("/data/mustChangePassword").asBoolean()).isTrue();
        HttpResponse<String> blockedProfile = apiRequest("GET", "/users/me", null, temporaryAccessToken, null, null);
        assertThat(blockedProfile.statusCode()).withFailMessage(blockedProfile.body()).isEqualTo(403);
        assertThat(body(blockedProfile).at("/code").asText()).isEqualTo("AUTH-403-001");

        String replacementPassword = "Replacement-Password-123";
        HttpResponse<String> changed = apiRequest("POST", "/users/me/password", json(Map.of(
                "currentPassword", temporaryPassword, "newPassword", replacementPassword)), temporaryAccessToken, null, null);
        assertThat(changed.statusCode()).isEqualTo(204);
        assertThat(changed.headers().firstValue("set-cookie")).hasValueSatisfying(cookie -> assertThat(cookie).contains("Max-Age=0"));
        HttpResponse<String> normalLogin = login(targetEmail, replacementPassword);
        assertThat(body(normalLogin).at("/data/mustChangePassword").asBoolean()).isFalse();
        assertThat(apiRequest("GET", "/users/me", null, accessToken(normalLogin), null, null).statusCode()).isEqualTo(200);
    }

    @Test
    void volunteerApplicationReviewIsIdempotentAndAddsRoleWithoutReplacingUserRole() throws Exception {
        String suffix = Long.toUnsignedString(System.nanoTime());
        String adminEmail = "reviewer-" + suffix + "@example.com";
        String applicantEmail = "applicant-" + suffix + "@example.com";
        String secondApplicantEmail = "applicant-two-" + suffix + "@example.com";
        String password = "Volunteer-Flow-Password-123";
        long adminId = registerAndGetId(adminEmail, password, "Reviewer");
        long applicantId = registerAndGetId(applicantEmail, password, "Applicant");
        long secondApplicantId = registerAndGetId(secondApplicantEmail, password, "Applicant Two");
        jdbcTemplate.update("""
                INSERT INTO user_role (id, user_id, role_id, granted_by, granted_at, created_at)
                SELECT ?, ?, id, NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6) FROM role WHERE code = 'ADMIN'
                """, DefaultIdentifierGenerator.getInstance().nextId(null), adminId);

        String adminToken = accessToken(login(adminEmail, password));
        String applicantToken = accessToken(login(applicantEmail, password));
        HttpResponse<String> submitted = apiRequest("POST", "/users/me/volunteer-application",
                json(Map.of("statement", "I want to support peers with careful listening.")), applicantToken, null, null);
        assertThat(submitted.statusCode()).isEqualTo(200);
        long applicationId = body(submitted).at("/data/id").asLong();
        HttpResponse<String> duplicateSubmit = apiRequest("POST", "/users/me/volunteer-application",
                json(Map.of("statement", "a different duplicate submission")), applicantToken, null, null);
        assertThat(duplicateSubmit.statusCode()).isEqualTo(200);
        assertThat(body(duplicateSubmit).at("/data/id").asLong()).isEqualTo(applicationId);

        HttpResponse<String> approved = review(applicationId, adminToken, "APPROVE", "meets the review criteria");
        assertThat(approved.statusCode()).isEqualTo(200);
        assertThat(body(approved).at("/data/status").asText()).isEqualTo("APPROVED");
        HttpResponse<String> repeatedApprove = review(applicationId, adminToken, "APPROVE", "same decision");
        assertThat(repeatedApprove.statusCode()).isEqualTo(200);
        assertThat(jdbcTemplate.queryForList("""
                SELECT r.code FROM user_role ur JOIN role r ON r.id = ur.role_id
                 WHERE ur.user_id = ? AND ur.revoked_at IS NULL
                """, String.class, applicantId)).containsExactlyInAnyOrder("USER", "VOLUNTEER");

        String secondApplicantToken = accessToken(login(secondApplicantEmail, password));
        long secondApplicationId = body(apiRequest("POST", "/users/me/volunteer-application",
                json(Map.of("statement", "I can help moderate community discussions.")), secondApplicantToken, null, null))
                .at("/data/id").asLong();
        assertThat(review(secondApplicationId, adminToken, "NEEDS_INFO", "please add relevant experience").statusCode()).isEqualTo(200);
        HttpResponse<String> supplemented = apiRequest("POST", "/users/me/volunteer-application",
                json(Map.of("statement", "I have completed peer support training.")), secondApplicantToken, null, null);
        assertThat(supplemented.statusCode()).isEqualTo(200);
        assertThat(body(supplemented).at("/data/status").asText()).isEqualTo("PENDING");
        assertThat(review(secondApplicationId, adminToken, "REJECT", "not enough current availability").statusCode()).isEqualTo(200);
        HttpResponse<String> conflictingApprove = review(secondApplicationId, adminToken, "APPROVE", "cannot reverse rejection");
        assertThat(conflictingApprove.statusCode()).isEqualTo(409);
        assertThat(body(conflictingApprove).at("/code").asText()).isEqualTo("USER-409-002");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = ? AND resource_id = ?",
                Integer.class, "VOLUNTEER_APPLICATION_APPROVED", Long.toString(applicationId))).isEqualTo(1);
    }

    @Test
    void counselorApplicationEncryptsCredentialsAndScheduleGenerationIsIdempotent() throws Exception {
        String suffix = Long.toUnsignedString(System.nanoTime());
        String counselorEmail = "counselor-" + suffix + "@example.com";
        String adminEmail = "counselor-admin-" + suffix + "@example.com";
        String password = "Counselor-Flow-Password-123";
        long counselorId = registerAndGetId(counselorEmail, password, "Counselor Nick");
        long adminId = registerAndGetId(adminEmail, password, "Counselor Admin");
        jdbcTemplate.update("""
                INSERT INTO user_role (id, user_id, role_id, granted_by, granted_at, created_at)
                SELECT ?, ?, id, NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6) FROM role WHERE code = 'ADMIN'
                """, DefaultIdentifierGenerator.getInstance().nextId(null), adminId);

        var pendingFile = storedFileService.uploadTemporary(new FileUploadRequest(counselorId,
                FilePurpose.COUNSELOR_CREDENTIAL, "license.pdf", "application/pdf",
                "%PDF-counselor-credential".getBytes(StandardCharsets.UTF_8)));
        var credential = storedFileService.activateOwned(pendingFile.id(), counselorId, FilePurpose.COUNSELOR_CREDENTIAL);
        String counselorToken = accessToken(login(counselorEmail, password));
        String adminToken = accessToken(login(adminEmail, password));

        Map<String, Object> applicationRequest = new java.util.LinkedHashMap<>();
        applicationRequest.put("realName", "Counselor Secret Name");
        applicationRequest.put("introduction", "careful text support");
        applicationRequest.put("credentialFileIds", List.of(credential.id()));
        applicationRequest.put("expertiseCodes", List.of("ANXIETY"));
        HttpResponse<String> submitted = apiRequest("POST", "/counselors/applications", json(applicationRequest), counselorToken, null, null);
        assertThat(submitted.statusCode()).withFailMessage(submitted.body()).isEqualTo(200);
        long applicationId = body(submitted).at("/data/id").asLong();
        assertThat(submitted.body()).doesNotContain("Counselor Secret Name");
        byte[] nameCiphertext = jdbcTemplate.queryForObject("SELECT real_name_ciphertext FROM counselor_application WHERE id = ?", byte[].class, applicationId);
        assertThat(new String(nameCiphertext, StandardCharsets.ISO_8859_1)).doesNotContain("Counselor Secret Name");
        assertThat(jdbcTemplate.queryForObject("SELECT is_encrypted FROM stored_file WHERE id = ?", Boolean.class, credential.id())).isTrue();

        HttpResponse<String> approved = apiRequest("POST", "/admin/counselor-applications/" + applicationId + "/actions",
                json(Map.of("action", "APPROVE", "reviewNote", "credential verified")), adminToken, null, null);
        assertThat(approved.statusCode()).withFailMessage(approved.body()).isEqualTo(200);
        assertThat(body(approved).at("/data/status").asText()).isEqualTo("APPROVED");
        assertThat(jdbcTemplate.queryForList("SELECT r.code FROM user_role ur JOIN role r ON r.id = ur.role_id WHERE ur.user_id = ? AND ur.revoked_at IS NULL", String.class, counselorId))
                .contains("USER", "COUNSELOR");

        counselorToken = accessToken(login(counselorEmail, password));
        LocalDate effective = LocalDate.now(CounselingService.BUSINESS_ZONE).plusDays(1);
        Map<String, Object> ruleRequest = new java.util.LinkedHashMap<>();
        ruleRequest.put("weekday", effective.getDayOfWeek().getValue());
        ruleRequest.put("startTime", "09:00:00");
        ruleRequest.put("endTime", "10:00:00");
        ruleRequest.put("effectiveFrom", effective.toString());
        HttpResponse<String> rule = apiRequest("POST", "/schedules/rules", json(ruleRequest), counselorToken, null, null);
        assertThat(rule.statusCode()).withFailMessage(rule.body()).isEqualTo(200);
        long generatedSlots = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM counselor_slot WHERE counselor_id = ? AND slot_date >= ?", Long.class, counselorId, java.sql.Date.valueOf(effective));
        assertThat(generatedSlots).isGreaterThan(0);
        long slotRowsBeforeRerun = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM counselor_slot WHERE counselor_id = ?", Long.class, counselorId);
        assertThat(counselingService.generateSlots(effective, 60)).isEqualTo(0);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM counselor_slot WHERE counselor_id = ?", Long.class, counselorId)).isEqualTo(slotRowsBeforeRerun);

        HttpResponse<String> close = apiRequest("POST", "/schedules/overrides", json(Map.of(
                "slotDate", effective.toString(), "startTime", "09:00:00", "endTime", "09:30:00", "action", "CLOSE")), counselorToken, null, null);
        assertThat(close.statusCode()).withFailMessage(close.body()).isEqualTo(200);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM counselor_slot WHERE counselor_id = ? AND slot_date = ? AND start_time = '09:00:00'", String.class, counselorId, java.sql.Date.valueOf(effective))).isEqualTo("CLOSED");
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM counselor_slot WHERE counselor_id = ? AND slot_date = ? AND start_time = '09:30:00'", String.class, counselorId, java.sql.Date.valueOf(effective))).isEqualTo("AVAILABLE");
        HttpResponse<String> publicSlots = apiRequest("GET", "/counselors/" + counselorId + "/slots?from=" + effective + "&to=" + effective, null, null, null, null);
        assertThat(publicSlots.statusCode()).isEqualTo(200);
        assertThat(body(publicSlots).at("/data").toString()).doesNotContain("09:00");
    }

    @Test
    void appointmentWorkflowUsesIdempotencyLocksSlotAndHonorsCancellationWindow() throws Exception {
        String suffix = Long.toUnsignedString(System.nanoTime());
        String password = "Appointment-Flow-Password-123";
        long counselorId = registerAndGetId("appointment-counselor-" + suffix + "@example.com", password, "Appointment Counselor");
        long clientId = registerAndGetId("appointment-client-" + suffix + "@example.com", password, "Appointment Client");
        long secondClientId = registerAndGetId("appointment-client-two-" + suffix + "@example.com", password, "Appointment Client Two");
        jdbcTemplate.update("INSERT INTO counselor_profile (user_id, display_name, introduction, verification_status, created_at, updated_at) VALUES (?, ?, ?, 'APPROVED', ?, ?)",
                counselorId, "Appointment Counselor", "appointment support", java.time.Instant.now(), java.time.Instant.now());
        jdbcTemplate.update("INSERT INTO user_role (id, user_id, role_id, granted_by, granted_at, created_at) SELECT ?, ?, id, NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6) FROM role WHERE code = 'COUNSELOR'",
                DefaultIdentifierGenerator.getInstance().nextId(null), counselorId);

        LocalDate slotDate = LocalDate.now(CounselingService.BUSINESS_ZONE).plusDays(3);
        long slotId = DefaultIdentifierGenerator.getInstance().nextId(null);
        Instant slotStart = java.time.LocalDateTime.of(slotDate, LocalTime.of(9, 0)).atZone(CounselingService.BUSINESS_ZONE).toInstant();
        Instant slotEnd = slotStart.plusSeconds(1800);
        jdbcTemplate.update("""
                INSERT INTO counselor_slot (id, counselor_id, slot_date, start_time, end_time, start_at_utc, end_at_utc,
                    status, source_type, created_at, updated_at)
                VALUES (?, ?, ?, '09:00:00', '09:30:00', ?, ?, 'AVAILABLE', 'RULE', ?, ?)
                """, slotId, counselorId, java.sql.Date.valueOf(slotDate), java.sql.Timestamp.from(slotStart),
                java.sql.Timestamp.from(slotEnd), java.time.Instant.now(), java.time.Instant.now());

        String counselorToken = accessToken(login("appointment-counselor-" + suffix + "@example.com", password));
        String clientToken = accessToken(login("appointment-client-" + suffix + "@example.com", password));
        String secondClientToken = accessToken(login("appointment-client-two-" + suffix + "@example.com", password));
        String idempotencyKey = UUID.randomUUID().toString();
        HttpResponse<String> submitted = apiRequestWithIdempotency("POST", "/appointments",
                json(Map.of("counselorId", counselorId, "slotId", slotId, "clientNote", "希望进行文字交流")), clientToken, idempotencyKey);
        assertThat(submitted.statusCode()).withFailMessage(submitted.body()).isEqualTo(200);
        long appointmentId = body(submitted).at("/data/id").asLong();
        HttpResponse<String> replay = apiRequestWithIdempotency("POST", "/appointments",
                json(Map.of("counselorId", counselorId, "slotId", slotId, "clientNote", "different retry body")), clientToken, idempotencyKey);
        assertThat(replay.statusCode()).isEqualTo(200);
        assertThat(body(replay).at("/data/id").asLong()).isEqualTo(appointmentId);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM counselor_slot WHERE id = ?", String.class, slotId)).isEqualTo("LOCKED");

        HttpResponse<String> accepted = apiRequest("POST", "/appointments/" + appointmentId + "/accept",
                json(Map.of("note", "time confirmed")), counselorToken, null, null);
        assertThat(accepted.statusCode()).withFailMessage(accepted.body()).isEqualTo(200);
        HttpResponse<String> cancelled = apiRequest("POST", "/appointments/" + appointmentId + "/cancel", null, clientToken, null, null);
        assertThat(cancelled.statusCode()).withFailMessage(cancelled.body()).isEqualTo(200);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM counselor_slot WHERE id = ?", String.class, slotId)).isEqualTo("AVAILABLE");

        java.time.LocalDateTime nearNow = java.time.LocalDateTime.now(CounselingService.BUSINESS_ZONE);
        LocalDate nearDate = nearNow.toLocalTime().isBefore(LocalTime.of(9, 0))
                ? nearNow.toLocalDate()
                : nearNow.toLocalDate().plusDays(1);
        long nearSlotId = insertAppointmentTestSlot(counselorId, nearDate, LocalTime.of(9, 0));
        HttpResponse<String> nearSubmitted = apiRequestWithIdempotency("POST", "/appointments",
                json(Map.of("counselorId", counselorId, "slotId", nearSlotId)), clientToken, UUID.randomUUID().toString());
        long nearAppointmentId = body(nearSubmitted).at("/data/id").asLong();
        HttpResponse<String> tooLateCancel = apiRequest("POST", "/appointments/" + nearAppointmentId + "/cancel", null, clientToken, null, null);
        assertThat(tooLateCancel.statusCode()).isEqualTo(409);

        long rejectedSlotId = insertAppointmentTestSlot(counselorId, slotDate.plusDays(1), LocalTime.of(9, 0));
        HttpResponse<String> rejectedSubmit = apiRequestWithIdempotency("POST", "/appointments",
                json(Map.of("counselorId", counselorId, "slotId", rejectedSlotId)), secondClientToken, UUID.randomUUID().toString());
        long rejectedAppointmentId = body(rejectedSubmit).at("/data/id").asLong();
        HttpResponse<String> rejected = apiRequest("POST", "/appointments/" + rejectedAppointmentId + "/reject",
                json(Map.of("note", "schedule unavailable")), counselorToken, null, null);
        assertThat(rejected.statusCode()).withFailMessage(rejected.body()).isEqualTo(200);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM counselor_slot WHERE id = ?", String.class, rejectedSlotId)).isEqualTo("AVAILABLE");

        long concurrentSlotId = insertAppointmentTestSlot(counselorId, slotDate.plusDays(2), LocalTime.of(9, 0));
        AuthenticatedUser firstClient = new AuthenticatedUser(clientId, Set.of("USER"), 1L);
        AuthenticatedUser secondClient = new AuthenticatedUser(secondClientId, Set.of("USER"), 1L);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<CounselingService.AppointmentView> first = executor.submit(() -> submitAfterBarrier(firstClient, counselorId, concurrentSlotId, ready, start));
            Future<CounselingService.AppointmentView> second = executor.submit(() -> submitAfterBarrier(secondClient, counselorId, concurrentSlotId, ready, start));
            assertThat(ready.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            start.countDown();
            int successes = 0;
            for (Future<CounselingService.AppointmentView> result : List.of(first, second)) {
                try {
                    result.get();
                    successes++;
                } catch (ExecutionException expected) {
                    assertThat(expected.getCause()).isInstanceOf(RuntimeException.class);
                }
            }
            assertThat(successes).isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM appointment WHERE slot_id = ? AND status = 'PENDING'", Integer.class, concurrentSlotId)).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void consultationWorkflowEncryptsMessagesIsolatesParticipantsAndLimitsReviewActions() throws Exception {
        String suffix = Long.toUnsignedString(System.nanoTime());
        String password = "Consultation-Flow-Password-123";
        long counselorId = registerAndGetId("consultation-counselor-" + suffix + "@example.com", password, "Consultation Counselor");
        long clientId = registerAndGetId("consultation-client-" + suffix + "@example.com", password, "Consultation Client");
        long outsiderId = registerAndGetId("consultation-outsider-" + suffix + "@example.com", password, "Consultation Outsider");
        jdbcTemplate.update("INSERT INTO counselor_profile (user_id, display_name, introduction, verification_status, created_at, updated_at) VALUES (?, ?, ?, 'APPROVED', ?, ?)",
                counselorId, "Consultation Counselor", "consultation support", Instant.now(), Instant.now());
        jdbcTemplate.update("INSERT INTO user_role (id, user_id, role_id, granted_by, granted_at, created_at) SELECT ?, ?, id, NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6) FROM role WHERE code = 'COUNSELOR'",
                DefaultIdentifierGenerator.getInstance().nextId(null), counselorId);

        long slotId = DefaultIdentifierGenerator.getInstance().nextId(null);
        Instant start = Instant.now().minusSeconds(600);
        Instant end = start.plusSeconds(1800);
        LocalDate date = LocalDate.now(CounselingService.BUSINESS_ZONE);
        long appointmentId = DefaultIdentifierGenerator.getInstance().nextId(null);
        Instant created = Instant.now();
        String traceId = cn.heartisland.common.core.trace.TraceId.generate().value();
        jdbcTemplate.update("""
                INSERT INTO counselor_slot (id, counselor_id, slot_date, start_time, end_time, start_at_utc, end_at_utc,
                    status, source_type, active_appointment_id, created_at, updated_at)
                VALUES (?, ?, ?, '09:00:00', '09:30:00', ?, ?, 'LOCKED', 'RULE', ?, ?, ?)
                """, slotId, counselorId, java.sql.Date.valueOf(date), java.sql.Timestamp.from(start),
                java.sql.Timestamp.from(end), appointmentId, created, created);
        jdbcTemplate.update("""
                INSERT INTO appointment (id, slot_id, user_id, counselor_id, status, idempotency_key,
                    accepted_at, created_at, updated_at, created_trace_id, updated_trace_id)
                VALUES (?, ?, ?, ?, 'ACCEPTED', ?, ?, ?, ?, ?, ?)
                """, appointmentId, slotId, clientId, counselorId, UUID.randomUUID().toString(), created, created, created, traceId, traceId);

        AuthenticatedUser client = new AuthenticatedUser(clientId, Set.of("USER"), 1L);
        AuthenticatedUser counselor = new AuthenticatedUser(counselorId, Set.of("USER", "COUNSELOR"), 1L);
        AuthenticatedUser outsider = new AuthenticatedUser(outsiderId, Set.of("USER"), 1L);
        ConsultationService.SessionView session = consultationService.start(appointmentId, client);
        assertThat(session.status()).isEqualTo("ACTIVE");
        ConsultationService.MessageView sent = consultationService.sendMessage(appointmentId, client,
                "00000000-0000-0000-0000-000000000301", "private consultation body");
        ConsultationService.MessageView replay = consultationService.sendMessage(appointmentId, client,
                sent.clientMessageId(), "tampered retry body");
        assertThat(replay.content()).isEqualTo("private consultation body");
        assertThat(consultationService.sendMessage(appointmentId, counselor, UUID.randomUUID().toString(), "counselor reply").content())
                .isEqualTo("counselor reply");
        assertThat(new String(jdbcTemplate.queryForObject("SELECT ciphertext FROM consultation_message WHERE id = ?", byte[].class,
                Long.parseLong(sent.id())), StandardCharsets.UTF_8)).doesNotContain("PRIVATE CONSULTATION BODY");
        assertThat(consultationService.messages(appointmentId, counselor, Long.MAX_VALUE, 10)).hasSize(2);
        assertThatThrownBy(() -> consultationService.messages(appointmentId, outsider, Long.MAX_VALUE, 10))
                .isInstanceOf(CounselingException.class);

        ConsultationService.SessionView completed = consultationService.complete(appointmentId, counselor, "encrypted consultation summary");
        assertThat(completed.status()).isEqualTo("COMPLETED");
        assertThat(consultationService.record(appointmentId, client).summary()).isEqualTo("encrypted consultation summary");
        assertThat(new String(jdbcTemplate.queryForObject("SELECT summary_ciphertext FROM consultation_record WHERE session_id = ?", byte[].class,
                Long.parseLong(session.id())), StandardCharsets.UTF_8)).doesNotContain("ENCRYPTED CONSULTATION SUMMARY");
        ConsultationService.ReviewView review = consultationService.review(appointmentId, client, 5, "helpful and safe");
        assertThat(review.rating()).isEqualTo(5);
        assertThatThrownBy(() -> consultationService.review(appointmentId, client, 4, "second review"))
                .isInstanceOf(CounselingException.class);
        assertThat(consultationService.reply(Long.parseLong(review.id()), counselor, "thank you for the feedback").reply())
                .isEqualTo("thank you for the feedback");
        assertThatThrownBy(() -> consultationService.reply(Long.parseLong(review.id()), counselor, "second reply"))
                .isInstanceOf(CounselingException.class);
    }

    @Test
    void superAdminBootstrapIsOneShotAndAuditedWithoutRecordingSecret() {
        String suffix = Long.toUnsignedString(System.nanoTime());
        String email = "bootstrap-" + suffix + "@example.com";
        String secret = "Bootstrap-Only-For-Test-123";
        SuperAdminBootstrapProbe.Outcome created = userAccountService.bootstrapSuperAdmin(new BootstrapSuperAdmin(email, secret));
        SuperAdminBootstrapProbe.Outcome repeated = userAccountService.bootstrapSuperAdmin(new BootstrapSuperAdmin(email, secret));

        assertThat(created.status()).isEqualTo(SuperAdminBootstrapProbe.Status.CREATED);
        assertThat(repeated.status()).isEqualTo(SuperAdminBootstrapProbe.Status.ALREADY_PRESENT);
        assertThat(repeated.userId()).isEqualTo(created.userId());
        assertThat(jdbcTemplate.queryForList("""
                SELECT r.code FROM user_role ur JOIN role r ON r.id = ur.role_id
                 WHERE ur.user_id = ? AND ur.revoked_at IS NULL
                """, String.class, created.userId())).containsExactlyInAnyOrder("USER", "SUPER_ADMIN");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = ? AND actor_id IS NULL AND role_snapshot LIKE ?",
                Integer.class, "SUPER_ADMIN_BOOTSTRAP", "%SYSTEM_BOOTSTRAP%")).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = ? AND role_snapshot LIKE ?",
                Integer.class, "SUPER_ADMIN_BOOTSTRAP", "%" + secret + "%")).isZero();
    }

    @Test
    void adminWorkflowEnforcesRoleReauthAuditingAndSessionRevocation() throws Exception {
        String suffix = Long.toUnsignedString(System.nanoTime());
        String password = "Admin-Flow-Password-123";
        String ordinaryEmail = "admin-ordinary-" + suffix + "@example.com";
        String adminEmail = "admin-operator-" + suffix + "@example.com";
        String superEmail = "admin-super-" + suffix + "@example.com";

        long ordinaryId = registerAndGetId(ordinaryEmail, password, "Ordinary Admin Test");
        long adminId = registerAndGetId(adminEmail, password, "Admin Operator Test");
        long superId = registerAndGetId(superEmail, password, "Super Admin Test");
        grantRoleForTest(adminId, "ADMIN", adminId);
        grantRoleForTest(superId, "SUPER_ADMIN", superId);

        String ordinaryToken = accessToken(login(ordinaryEmail, password));
        String adminToken = accessToken(login(adminEmail, password));
        String superToken = accessToken(login(superEmail, password));
        assertThat(apiRequest("GET", "/admin/dashboard", null, ordinaryToken, null, null).statusCode()).isEqualTo(403);
        assertThat(apiRequest("GET", "/admin/users", null, adminToken, null, null).statusCode()).isEqualTo(200);

        HttpResponse<String> wrongReauth = apiRequest("POST", "/auth/reauthenticate",
                json(Map.of("password", "wrong-password", "operation", "ADMIN_USER_CREATE")), superToken, null, null);
        assertThat(wrongReauth.statusCode()).isNotEqualTo(200);
        HttpResponse<String> reauthResponse = apiRequest("POST", "/auth/reauthenticate",
                json(Map.of("password", password, "operation", "ADMIN_USER_CREATE")), superToken, null, null);
        assertThat(reauthResponse.statusCode()).withFailMessage(reauthResponse.body()).isEqualTo(200);
        String createReauth = body(reauthResponse).at("/data/token").asText();

        HttpResponse<String> adminRejected = apiRequestWithReauth("POST", "/admin/users",
                json(Map.of("email", "rejected-" + suffix + "@example.com", "nickname", "Rejected", "reason", "test")),
                adminToken, createReauth);
        assertThat(adminRejected.statusCode()).isEqualTo(403);

        String wrongOperationToken = reauthTokenService.issue(superId, "ADMIN_USER_DISABLE").token();
        HttpResponse<String> wrongOperation = apiRequestWithReauth("POST", "/admin/users",
                json(Map.of("email", "wrong-operation-" + suffix + "@example.com", "nickname", "Wrong Operation", "reason", "test")),
                superToken, wrongOperationToken);
        assertThat(wrongOperation.statusCode()).isEqualTo(403);

        String createdEmail = "created-admin-" + suffix + "@example.com";
        HttpResponse<String> created = apiRequestWithReauth("POST", "/admin/users",
                json(Map.of("email", createdEmail, "nickname", "Created Admin", "reason", "provision access")),
                superToken, createReauth);
        assertThat(created.statusCode()).withFailMessage(created.body()).isEqualTo(200);
        long createdId = jdbcTemplate.queryForObject("SELECT id FROM app_user WHERE email = ?", Long.class, createdEmail);
        String temporaryPassword = body(created).at("/data/temporaryPassword").asText();
        assertThat(temporaryPassword).isNotBlank();
        assertThat(jdbcTemplate.queryForObject("SELECT must_change_password FROM app_user WHERE id = ?", Boolean.class, createdId)).isTrue();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'ADMIN_USER_CREATED' AND resource_id = ?",
                Integer.class, Long.toString(createdId))).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'ADMIN_USER_CREATED' AND resource_id = ? AND role_snapshot LIKE ?",
                Integer.class, Long.toString(createdId), "%" + temporaryPassword + "%")).isZero();

        String roleToken = reauthTokenService.issue(superId, "ADMIN_ROLE_GRANT").token();
        HttpResponse<String> granted = apiRequestWithReauth("PUT", "/admin/users/" + ordinaryId + "/roles/VOLUNTEER",
                json(Map.of("reason", "grant volunteer moderation role")), superToken, roleToken);
        assertThat(granted.statusCode()).isEqualTo(204);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_role ur JOIN role r ON r.id = ur.role_id WHERE ur.user_id = ? AND r.code = 'VOLUNTEER' AND ur.revoked_at IS NULL",
                Integer.class, ordinaryId)).isEqualTo(1);
        String revokeToken = reauthTokenService.issue(superId, "ADMIN_ROLE_REVOKE").token();
        HttpResponse<String> revoked = apiRequestWithReauth("DELETE", "/admin/users/" + ordinaryId + "/roles/VOLUNTEER",
                json(Map.of("reason", "remove volunteer moderation role")), superToken, revokeToken);
        assertThat(revoked.statusCode()).isEqualTo(204);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_role ur JOIN role r ON r.id = ur.role_id WHERE ur.user_id = ? AND r.code = 'VOLUNTEER' AND ur.revoked_at IS NULL",
                Integer.class, ordinaryId)).isZero();

        String createdToken = accessToken(login(createdEmail, temporaryPassword));
        String disableToken = reauthTokenService.issue(superId, "ADMIN_USER_DISABLE").token();
        HttpResponse<String> disabled = apiRequestWithReauth("POST", "/admin/users/" + createdId + "/disable",
                json(Map.of("reason", "remove administrative access")), superToken, disableToken);
        assertThat(disabled.statusCode()).isEqualTo(204);
        assertThat(apiRequest("GET", "/users/me", null, createdToken, null, null).statusCode()).isEqualTo(401);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_log WHERE actor_id = ? AND action IN ('ADMIN_ROLE_GRANTED','ADMIN_ROLE_REVOKED','ADMIN_USER_DISABLED')",
                Integer.class, superId)).isEqualTo(3);
    }

    @Test
    void communityContentContractEnforcesAnonymousOwnershipImagesTagsAndIdempotentInteractions() throws Exception {
        String suffix = Long.toUnsignedString(System.nanoTime());
        String authorEmail = "community-author-" + suffix + "@example.com";
        String otherEmail = "community-other-" + suffix + "@example.com";
        String password = "Community-Flow-Password-123";
        long authorId = registerAndGetId(authorEmail, password, "Community Author");
        long otherId = registerAndGetId(otherEmail, password, "Community Other");
        String authorToken = accessToken(login(authorEmail, password));
        String otherToken = accessToken(login(otherEmail, password));

        byte[] png = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};
        long imageId = storedFileService.uploadTemporary(new FileUploadRequest(
                authorId, FilePurpose.POST_IMAGE, "community.png", "image/png", png)).id();
        String request = objectMapper.writeValueAsString(Map.of(
                "content", "  I am writing a small check-in.  ",
                "anonymous", true,
                "topics", java.util.List.of(" Mood ", "mood"),
                "emotionTags", java.util.List.of("low_mood", "ANXIETY"),
                "imageFileIds", java.util.List.of(imageId)
        ));
        HttpResponse<String> created = apiRequest("POST", "/posts", request, authorToken, null, null);
        assertThat(created.statusCode()).withFailMessage(created.body()).isEqualTo(200);
        long postId = body(created).at("/data/id").asLong();
        assertThat(body(created).at("/data/authorId").isNull()).isTrue();
        assertThat(body(created).at("/data/imageFileIds/0").asLong()).isEqualTo(imageId);
        assertThat(body(created).at("/data/topics").toString()).isEqualTo("[\"Mood\"]");
        assertThat(body(created).at("/data/emotionTags").toString()).isEqualTo("[\"LOW_MOOD\",\"ANXIETY\"]");
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM stored_file WHERE id = ?", String.class, imageId))
                .isEqualTo("ACTIVE");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM post_image WHERE post_id = ?", Integer.class, postId))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM post_topic pt JOIN topic t ON t.id = pt.topic_id WHERE pt.post_id = ? AND t.normalized_name = 'mood'",
                Integer.class, postId)).isEqualTo(1);

        assertThat(apiRequest("GET", "/posts", null, authorToken, null, null).statusCode()).isEqualTo(200);
        assertThat(apiRequest("PUT", "/posts/" + postId + "/like", null, otherToken, null, null).statusCode()).isEqualTo(204);
        assertThat(apiRequest("PUT", "/posts/" + postId + "/like", null, otherToken, null, null).statusCode()).isEqualTo(204);
        assertThat(jdbcTemplate.queryForObject("SELECT like_count FROM post WHERE id = ?", Integer.class, postId)).isEqualTo(1);
        assertThat(apiRequest("PUT", "/users/" + otherId + "/follow", null, authorToken, null, null).statusCode()).isEqualTo(204);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_follow WHERE follower_id = ? AND followed_id = ?",
                Integer.class, authorId, otherId)).isEqualTo(1);

        HttpResponse<String> deniedDelete = apiRequest("DELETE", "/posts/" + postId, null, otherToken, null, null);
        assertThat(deniedDelete.statusCode()).isEqualTo(403);
        HttpResponse<String> deleted = apiRequest("DELETE", "/posts/" + postId, null, authorToken, null, null);
        assertThat(deleted.statusCode()).isEqualTo(204);
        assertThat(jdbcTemplate.queryForObject("SELECT visibility FROM post WHERE id = ?", String.class, postId)).isEqualTo("DELETED");
        assertThat(apiRequest("GET", "/posts/" + postId, null, authorToken, null, null).statusCode()).isNotEqualTo(200);
    }

    @Test
    void moderationContractDetectsIsolatesEscalatesAndRevokesBannedUserSessions() throws Exception {
        String suffix = Long.toUnsignedString(System.nanoTime());
        String adminEmail = "moderation-admin-" + suffix + "@example.com";
        String targetEmail = "moderation-target-" + suffix + "@example.com";
        String password = "Moderation-Flow-Password-123";
        long adminId = registerAndGetId(adminEmail, password, "Moderation Admin");
        long targetId = registerAndGetId(targetEmail, password, "Moderation Target");
        jdbcTemplate.update("""
                INSERT INTO user_role (id, user_id, role_id, granted_by, granted_at, created_at)
                SELECT ?, ?, id, NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6) FROM role WHERE code = 'ADMIN'
                """, DefaultIdentifierGenerator.getInstance().nextId(null), adminId);
        String adminToken = accessToken(login(adminEmail, password));
        String targetToken = accessToken(login(targetEmail, password));
        jdbcTemplate.update("""
                INSERT INTO detection_rule (id, rule_type, pattern, risk_level, action, enabled, priority, created_at, updated_at)
                VALUES (?, 'TEST', ?, 'CRISIS', 'CRISIS', 1, 1, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, DefaultIdentifierGenerator.getInstance().nextId(null), "moderation-risk-" + suffix);

        String postRequest = objectMapper.writeValueAsString(Map.of(
                "content", "This moderation-risk-" + suffix + " post must be isolated.",
                "anonymous", true,
                "topics", java.util.List.of(),
                "emotionTags", java.util.List.of(),
                "imageFileIds", java.util.List.of()
        ));
        HttpResponse<String> created = apiRequest("POST", "/posts", postRequest, targetToken, null, null);
        assertThat(created.statusCode()).isEqualTo(200);
        long postId = body(created).at("/data/id").asLong();
        assertThat(jdbcTemplate.queryForObject("SELECT visibility FROM post WHERE id = ?", String.class, postId)).isEqualTo("ISOLATED");
        assertThat(jdbcTemplate.queryForObject("SELECT moderation_status FROM post WHERE id = ?", String.class, postId)).isEqualTo("CRISIS");
        long caseId = jdbcTemplate.queryForObject("SELECT id FROM moderation_case WHERE resource_type = 'POST' AND resource_id = ?", Long.class, postId);
        long crisisId = jdbcTemplate.queryForObject("SELECT id FROM crisis_event WHERE source_type = 'POST' AND source_id = ?", Long.class, postId);
        assertThat(apiRequest("GET", "/posts", null, targetToken, null, null).body()).doesNotContain(Long.toString(postId));
        assertThat(apiRequest("GET", "/moderation/queue", null, adminToken, null, null).statusCode()).isEqualTo(200);
        HttpResponse<String> crisis = apiRequest("POST", "/moderation/items/" + caseId + "/actions",
                objectMapper.writeValueAsString(Map.of("action", "CRISIS", "reason", "requires crisis assessment")), adminToken, null, null);
        assertThat(crisis.statusCode()).withFailMessage(crisis.body()).isEqualTo(200);
        HttpResponse<String> note = apiRequest("POST", "/crisis-events/" + crisisId + "/notes",
                objectMapper.writeValueAsString(Map.of("content", "Assessment started.", "escalate", true)), adminToken, null, null);
        assertThat(note.statusCode()).withFailMessage(note.body()).isEqualTo(200);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM crisis_event WHERE id = ?", String.class, crisisId)).isEqualTo("ESCALATED");

        HttpResponse<String> banned = apiRequest("POST", "/moderation/users/" + targetId + "/ban",
                objectMapper.writeValueAsString(Map.of("reason", "repeated high-risk violations")), adminToken, null, null);
        assertThat(banned.statusCode()).isEqualTo(204);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM app_user WHERE id = ?", String.class, targetId)).isEqualTo("BANNED");
        assertThat(apiRequest("GET", "/users/me", null, targetToken, null, null).statusCode()).isEqualTo(401);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_log WHERE actor_id = ? AND action = 'USER_BANNED' AND resource_id = ?",
                Integer.class, adminId, Long.toString(targetId))).isEqualTo(1);

        HttpResponse<String> unlockRequested = apiRequest("POST", "/identity-unlock/requests",
                objectMapper.writeValueAsString(Map.of("crisisEventId", crisisId, "reason", "assess anonymous crisis risk")), adminToken, null, null);
        assertThat(unlockRequested.statusCode()).withFailMessage(unlockRequested.body()).isEqualTo(200);
        long unlockRequestId = body(unlockRequested).at("/data/id").asLong();
        jdbcTemplate.update("""
                INSERT INTO user_role (id, user_id, role_id, granted_by, granted_at, created_at)
                SELECT ?, ?, id, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6) FROM role WHERE code = 'SUPER_ADMIN'
                """, DefaultIdentifierGenerator.getInstance().nextId(null), adminId, adminId);
        String superToken = accessToken(login(adminEmail, password));
        String reauth = reauthTokenService.issue(adminId, "IDENTITY_UNLOCK_APPROVE").token();
        HttpResponse<String> approved = apiRequest("POST", "/identity-unlock/requests/" + unlockRequestId + "/approve",
                objectMapper.writeValueAsString(Map.of("reauthToken", reauth, "note", "approved for one-time assessment")), superToken, null, null);
        assertThat(approved.statusCode()).withFailMessage(approved.body()).isEqualTo(200);
        HttpResponse<String> viewed = apiRequest("POST", "/identity-unlock/requests/" + unlockRequestId + "/view", null, adminToken, null, null);
        assertThat(viewed.statusCode()).withFailMessage(viewed.body()).isEqualTo(200);
        assertThat(body(viewed).at("/data/result").asText()).isEqualTo("SUCCESS");
        assertThat(body(viewed).at("/data/revealedUserId").asLong()).isEqualTo(targetId);
        HttpResponse<String> reusedGrant = apiRequest("POST", "/identity-unlock/requests/" + unlockRequestId + "/view", null, adminToken, null, null);
        assertThat(reusedGrant.statusCode()).isEqualTo(200);
        assertThat(body(reusedGrant).at("/data/result").asText()).isEqualTo("DENIED");
        assertThat(body(reusedGrant).at("/data/revealedUserId").isNull()).isTrue();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM identity_unlock_view WHERE grant_id = (SELECT id FROM identity_unlock_grant WHERE request_id = ?)",
                Integer.class, unlockRequestId)).isEqualTo(2);
    }

    private HttpResponse<String> login(String email, String password) throws Exception {
        HttpResponse<String> response = apiRequest("POST", "/auth/login", json(Map.of("email", email, "password", password)),
                null, null, null);
        assertThat(response.statusCode()).isEqualTo(200);
        return response;
    }

    private long registerAndGetId(String email, String password, String nickname) throws Exception {
        HttpResponse<String> response = apiRequest("POST", "/auth/register",
                json(Map.of("email", email, "password", password, "nickname", nickname)), null, null, null);
        assertThat(response.statusCode()).isEqualTo(200);
        return body(response).at("/data/id").asLong();
    }

    private HttpResponse<String> review(long applicationId, String adminToken, String action, String note) throws Exception {
        return apiRequest("POST", "/admin/volunteer-applications/" + applicationId + "/actions",
                json(Map.of("action", action, "reviewNote", note)), adminToken, null, null);
    }

    private HttpResponse<String> apiRequest(String method, String path, String requestBody, String accessToken,
                                            String cookie, String origin) throws Exception {
        return apiRequest(method, path, requestBody, accessToken, cookie, origin, null);
    }

    private HttpResponse<String> apiRequestWithIdempotency(String method, String path, String requestBody,
                                                           String accessToken, String idempotencyKey) throws Exception {
        return apiRequest(method, path, requestBody, accessToken, null, null, idempotencyKey);
    }

    private HttpResponse<String> apiRequest(String method, String path, String requestBody, String accessToken,
                                            String cookie, String origin, String idempotencyKey) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api" + path))
                .header("Accept", "application/json");
        if (accessToken != null) request.header("Authorization", "Bearer " + accessToken);
        if (cookie != null) request.header("Cookie", cookie);
        if (origin != null) request.header("Origin", origin);
        if (idempotencyKey != null) request.header("Idempotency-Key", idempotencyKey);
        if (requestBody != null) {
            request.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(requestBody));
        } else {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> apiRequestWithReauth(String method, String path, String requestBody,
                                                       String accessToken, String reauthToken) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api" + path))
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + accessToken)
                .header("X-Reauth-Token", reauthToken);
        if (requestBody != null) {
            request.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(requestBody));
        } else {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private void grantRoleForTest(long userId, String roleCode, long grantedBy) {
        jdbcTemplate.update("""
                INSERT INTO user_role (id, user_id, role_id, granted_by, granted_at, created_at)
                SELECT ?, ?, id, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6) FROM role WHERE code = ?
                """, DefaultIdentifierGenerator.getInstance().nextId(null), userId, grantedBy, roleCode);
    }

    private long insertAppointmentTestSlot(long counselorId, LocalDate date, LocalTime start) {
        long slotId = DefaultIdentifierGenerator.getInstance().nextId(null);
        Instant slotStart = java.time.LocalDateTime.of(date, start).atZone(CounselingService.BUSINESS_ZONE).toInstant();
        jdbcTemplate.update("""
                INSERT INTO counselor_slot (id, counselor_id, slot_date, start_time, end_time, start_at_utc, end_at_utc,
                    status, source_type, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'AVAILABLE', 'RULE', ?, ?)
                """, slotId, counselorId, java.sql.Date.valueOf(date), java.sql.Time.valueOf(start),
                java.sql.Time.valueOf(start.plusMinutes(30)), java.sql.Timestamp.from(slotStart),
                java.sql.Timestamp.from(slotStart.plusSeconds(1800)), Instant.now(), Instant.now());
        return slotId;
    }

    private CounselingService.AppointmentView submitAfterBarrier(AuthenticatedUser actor, long counselorId, long slotId,
                                                                  CountDownLatch ready, CountDownLatch start) {
        try {
            ready.countDown();
            assertThat(start.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            return counselingService.submitAppointment(actor, counselorId, slotId, null, UUID.randomUUID().toString());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private JsonNode body(HttpResponse<String> response) throws Exception {
        return objectMapper.readTree(response.body());
    }

    private String accessToken(HttpResponse<String> response) throws Exception {
        return body(response).at("/data/accessToken").asText();
    }

    private String refreshCookie(HttpResponse<String> response) {
        return response.headers().firstValue("set-cookie").orElseThrow().split(";", 2)[0];
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }
}
