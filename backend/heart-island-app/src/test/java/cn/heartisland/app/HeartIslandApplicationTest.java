package cn.heartisland.app;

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
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import javax.sql.DataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DatabaseMetaData;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Application-level assembly evidence for B-01 + C-02R + C-03 + C-04. The test boots a real
 * Spring Boot web context backed by a Testcontainers MySQL so that common-persistence
 * (MyBatis-Plus + Flyway + outbox dispatcher) and common-log (OTel bridge + audit
 * writer + transactional audit service) are wired exactly as plan.md section 5.10.4
 * requires. The health endpoint continues to surface the application readiness signal.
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
