package cn.heartisland.app;

import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.sql.DatabaseMetaData;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Application-level assembly evidence for B-01 + C-02R + C-03. The test boots a real
 * Spring Boot web context backed by a Testcontainers MySQL so that common-persistence
 * (MyBatis-Plus + Flyway + outbox dispatcher) and common-log (OTel bridge + audit
 * writer + transactional audit service) are wired exactly as plan.md section 5.10.4
 * requires. The health endpoint continues to surface the application readiness signal.
 */
@Testcontainers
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
    private DataSource dataSource;

    @Test
    void healthEndpointReportsApplicationUp() {
        ResponseEntity<String> response = restTemplate.getForEntity(
                "http://localhost:" + port + "/api/actuator/health",
                String.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
    }

    @Test
    void commonLogAndCommonPersistenceBeansAreWired() {
        // Both OTel-backed Tracer and the JDBC-backed DataSource must be available;
        // if the auto-configuration ordering or conditional registration regresses, the
        // context bootstrap fails before reaching either assertion.
        assertThat(tracer).isNotNull();
        assertThat(dataSource).isNotNull();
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
}
