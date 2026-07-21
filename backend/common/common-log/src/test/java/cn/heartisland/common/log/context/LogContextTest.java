package cn.heartisland.common.log.context;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class LogContextTest {
    @AfterEach void clear() { MDC.clear(); }
    @Test void restoresPreviousContext() {
        MDC.put("userId", "7");
        try (LogContext ignored = LogContext.open(42, List.of("USER", "VOLUNTEER"))) {
            assertThat(MDC.get("userId")).isEqualTo("42");
            assertThat(MDC.get("roles")).isEqualTo("USER,VOLUNTEER");
        }
        assertThat(MDC.get("userId")).isEqualTo("7");
        assertThat(MDC.get("roles")).isNull();
    }
}
