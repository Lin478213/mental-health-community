package cn.heartisland.common.file;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.file.config.CommonFileAutoConfiguration;
import cn.heartisland.common.file.entity.FilePurpose;
import cn.heartisland.common.file.entity.FileStatus;
import cn.heartisland.common.file.entity.FileUploadRequest;
import cn.heartisland.common.file.service.StoredFileService;
import cn.heartisland.common.persistence.audit.AuditActorProvider;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.OptionalLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest(
        classes = CommonFileIntegrationTest.TestApplication.class,
        properties = {
                "heart-island.file.storage-root=${java.io.tmpdir}/heart-island-common-file-test",
                "heart-island.crypto.current-key-version=v1",
                "heart-island.crypto.keys.v1=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
        }
)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CommonFileIntegrationTest {

    private static final TraceId TRACE = TraceId.of("33333333333333333333333333333333");

    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4.5")
            .withDatabaseName("heart_island_file_test")
            .withUsername("heart_island")
            .withPassword("heart_island_test");

    @Autowired
    private StoredFileService files;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private HikariDataSource dataSource;

    @AfterAll
    void closeConnectionsBeforeContainerStops() {
        dataSource.close();
    }

    @Test
    void uploadsActivatesAndReadsPostImageWithoutExposingAbsolutePath() {
        var pending = files.uploadTemporary(new FileUploadRequest(
                42L, FilePurpose.POST_IMAGE, "../mood.png", "image/png", png()));
        assertThat(pending.status()).isEqualTo(FileStatus.PENDING);
        assertThat(pending.storageKey()).startsWith("tmp/post_image/");
        assertThat(pending.storageKey()).doesNotContain(":").doesNotContain("..");
        assertThat(pending.createdTraceId()).isEqualTo(TRACE.value());

        var active = files.activate(pending.id());
        assertThat(active.status()).isEqualTo(FileStatus.ACTIVE);
        assertThat(active.storageKey()).startsWith("post_image/" + pending.id() + "/");

        var opened = files.open(pending.id(), 42L);
        assertThat(opened.content()).isEqualTo(png());
        assertThat(opened.metadata().storageKey()).doesNotContain(System.getProperty("java.io.tmpdir"));
    }

    @Test
    void rejectsNonOwnerRead() {
        var pending = files.uploadTemporary(new FileUploadRequest(
                42L, FilePurpose.POST_IMAGE, "mood.png", "image/png", png()));
        files.activate(pending.id());

        assertThatThrownBy(() -> files.open(pending.id(), 99L))
                .isInstanceOf(FileException.class)
                .extracting("errorCode")
                .isEqualTo(FileErrorCode.FILE_ACCESS_DENIED);
    }

    @Test
    void credentialMaterialIsEncryptedAtRestAndReadableByOwnerPolicy() throws Exception {
        byte[] pdf = "%PDF-credential-secret".getBytes(StandardCharsets.UTF_8);
        var pending = files.uploadTemporary(new FileUploadRequest(
                7L, FilePurpose.COUNSELOR_CREDENTIAL, "license.pdf", "application/pdf", pdf));
        assertThat(pending.encrypted()).isTrue();
        assertThat(pending.keyVersion()).isEqualTo("v1");

        Path storedPath = Path.of(System.getProperty("java.io.tmpdir"), "heart-island-common-file-test")
                .resolve(pending.storageKey()).normalize();
        byte[] storedBytes = Files.readAllBytes(storedPath);
        assertThat(storedBytes).isNotEqualTo(pdf);
        assertThat(new String(storedBytes, StandardCharsets.ISO_8859_1)).doesNotContain("credential-secret");

        files.activate(pending.id());
        assertThat(files.open(pending.id(), 7L).content()).isEqualTo(pdf);
    }

    @Test
    void storedFileMigrationCreatesExpectedConstraints() {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'stored_file'
                  AND index_name = 'idx_stored_file_owner_purpose_status'
                """, Integer.class);
        assertThat(count).isGreaterThan(0);
    }

    static byte[] png() {
        return new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import(CommonFileAutoConfiguration.class)
    static class TestApplication {
        @Bean
        TraceContextView traceContextView() {
            return () -> Optional.of(TRACE);
        }

        @Bean
        AuditActorProvider auditActorProvider() {
            return () -> OptionalLong.of(42L);
        }

        @Bean
        Clock clock() {
            return Clock.fixed(Instant.parse("2026-07-22T16:20:00Z"), ZoneOffset.UTC);
        }
    }
}
