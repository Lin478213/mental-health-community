package cn.heartisland.app;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarInputStream;
import java.util.jar.JarFile;

import static org.assertj.core.api.Assertions.assertThat;

class HeartIslandPackagingIT {

    @Test
    void repackagedJarContainsCommonModulesAndMigrationResources() throws Exception {
        Path jarPath = Path.of("target", "heart-island-app-0.1.0-SNAPSHOT.jar");
        assertThat(jarPath).exists();

        try (JarFile appJar = new JarFile(jarPath.toFile())) {
            assertThat(appJar.getEntry("BOOT-INF/lib/common-persistence-0.1.0-SNAPSHOT.jar")).isNotNull();
            assertThat(appJar.getEntry("BOOT-INF/lib/common-log-0.1.0-SNAPSHOT.jar")).isNotNull();
            assertThat(appJar.getEntry("BOOT-INF/lib/common-web-0.1.0-SNAPSHOT.jar")).isNotNull();
            assertThat(appJar.getEntry("BOOT-INF/lib/common-redis-0.1.0-SNAPSHOT.jar")).isNotNull();
            assertThat(appJar.getEntry("BOOT-INF/lib/common-security-0.1.0-SNAPSHOT.jar")).isNotNull();
            assertThat(appJar.getEntry("BOOT-INF/lib/common-crypto-0.1.0-SNAPSHOT.jar")).isNotNull();
            assertThat(appJar.getEntry("BOOT-INF/lib/common-file-0.1.0-SNAPSHOT.jar")).isNotNull();
            assertThat(appJar.getEntry("BOOT-INF/lib/common-scheduling-0.1.0-SNAPSHOT.jar")).isNotNull();
            assertThat(appJar.getEntry("BOOT-INF/lib/messaging-0.1.0-SNAPSHOT.jar")).isNotNull();
            assertThat(appJar.getEntry("BOOT-INF/lib/counseling-0.1.0-SNAPSHOT.jar")).isNotNull();
            assertThat(appJar.getEntry("BOOT-INF/lib/notification-0.1.0-SNAPSHOT.jar")).isNotNull();
            assertThat(appJar.getEntry("BOOT-INF/lib/admin-0.1.0-SNAPSHOT.jar")).isNotNull();
            assertThat(appJar.getEntry("BOOT-INF/lib/assessment-0.1.0-SNAPSHOT.jar")).isNotNull();

            assertThat(nestedJarEntries(appJar, "BOOT-INF/lib/common-persistence-0.1.0-SNAPSHOT.jar")).contains(
                    "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports",
                    "db/migration/V20260721090000__common_create_outbox.sql",
                    "db/migration/V20260721120000__common_extend_outbox_envelope.sql"
            );
            assertThat(nestedJarEntries(appJar, "BOOT-INF/lib/common-log-0.1.0-SNAPSHOT.jar")).contains(
                    "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports",
                    "db/migration/V20260721090200__common_create_audit_log.sql"
            );
            assertThat(nestedJarEntries(appJar, "BOOT-INF/lib/common-file-0.1.0-SNAPSHOT.jar")).contains(
                    "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports",
                    "db/migration/V20260722162000__common_create_stored_file.sql",
                    "db/migration/V20260723171000__common_extend_stored_file_content_aad.sql"
            );
            assertThat(nestedJarEntries(appJar, "BOOT-INF/lib/common-scheduling-0.1.0-SNAPSHOT.jar")).contains(
                    "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports",
                    "db/migration/V20260722170000__common_create_scheduled_task_run.sql"
            );
            assertThat(nestedJarEntries(appJar, "BOOT-INF/lib/messaging-0.1.0-SNAPSHOT.jar")).contains(
                    "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports",
                    "db/migration/V20260723150000__messaging_create_direct_tables.sql",
                    "db/migration/V20260723160000__messaging_create_anonymous_chat_tables.sql"
            );
            assertThat(nestedJarEntries(appJar, "BOOT-INF/lib/counseling-0.1.0-SNAPSHOT.jar")).contains(
                    "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports",
                    "db/migration/V20260723170000__counseling_create_application_schedule_tables.sql",
                    "db/migration/V20260723172000__counseling_create_appointment_table.sql",
                    "db/migration/V20260723173000__counseling_create_consultation_tables.sql"
            );
            assertThat(nestedJarEntries(appJar, "BOOT-INF/lib/notification-0.1.0-SNAPSHOT.jar")).contains(
                    "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports",
                    "db/migration/V20260723180000__notification_create_tables.sql"
            );
            assertThat(nestedJarEntries(appJar, "BOOT-INF/lib/assessment-0.1.0-SNAPSHOT.jar")).contains(
                    "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports",
                    "db/migration/V20260724100000__assessment_create_tables.sql",
                    "db/migration/V20260724101000__assessment_add_interpreting_status.sql"
            );
        }
    }

    private static Set<String> nestedJarEntries(JarFile appJar, String entryName) throws IOException {
        JarEntry nestedJar = appJar.getJarEntry(entryName);
        assertThat(nestedJar).as("nested jar " + entryName).isNotNull();
        try (InputStream input = appJar.getInputStream(nestedJar)) {
            byte[] bytes = toByteArray(input);
            try (JarInputStream nested = new JarInputStream(new ByteArrayInputStream(bytes))) {
                java.util.LinkedHashSet<String> entries = new java.util.LinkedHashSet<>();
                JarEntry entry;
                while ((entry = nested.getNextJarEntry()) != null) {
                    entries.add(entry.getName());
                }
                return entries;
            }
        }
    }

    private static byte[] toByteArray(InputStream input) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        input.transferTo(out);
        return out.toByteArray();
    }
}
