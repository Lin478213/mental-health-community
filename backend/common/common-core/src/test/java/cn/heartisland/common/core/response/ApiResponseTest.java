package cn.heartisland.common.core.response;

import cn.heartisland.common.core.error.CommonErrorCode;
import cn.heartisland.common.core.trace.TraceId;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class ApiResponseTest {
    private static final TraceId TRACE_ID = TraceId.of("0123456789abcdef0123456789abcdef");
    private static final Instant NOW = Instant.parse("2026-07-21T09:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void createsStableSuccessResponse() {
        ApiResponse<String> response = ApiResponse.success("content", TRACE_ID, CLOCK);

        assertThat(response.code()).isEqualTo("OK");
        assertThat(response.message()).isEqualTo("成功");
        assertThat(response.data()).isEqualTo("content");
        assertThat(response.traceId()).isEqualTo(TRACE_ID.value());
        assertThat(response.timestamp()).isEqualTo(NOW);
        assertThat(response.successful()).isTrue();
    }

    @Test
    void createsStableFailureResponseWithoutData() {
        ApiResponse<Void> response = ApiResponse.failure(CommonErrorCode.ACCESS_DENIED, TRACE_ID, CLOCK);

        assertThat(response.code()).isEqualTo("COMMON-403-001");
        assertThat(response.data()).isNull();
        assertThat(response.successful()).isFalse();
    }
}
