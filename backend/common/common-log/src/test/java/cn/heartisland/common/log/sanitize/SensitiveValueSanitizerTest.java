package cn.heartisland.common.log.sanitize;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class SensitiveValueSanitizerTest {
    private final SensitiveValueSanitizer sanitizer = new SensitiveValueSanitizer();
    @Test void redactsSensitiveFields() {
        assertThat(sanitizer.sanitize("Authorization", "Bearer secret")).isEqualTo("[REDACTED]");
        assertThat(sanitizer.sanitize("consultationContent", "private")).isEqualTo("[REDACTED]");
    }
    @Test void preservesOperationalFields() {
        assertThat(sanitizer.sanitize("status", "accepted")).isEqualTo("accepted");
    }
}
