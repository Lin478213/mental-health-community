package cn.heartisland.common.core.trace;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TraceIdTest {

    @Test
    void generatesValidUniqueTraceIds() {
        TraceId first = TraceId.generate();
        TraceId second = TraceId.generate();

        assertThat(first.value()).matches("[0-9a-f]{32}");
        assertThat(second).isNotEqualTo(first);
    }

    @Test
    void rejectsUppercaseMalformedAndZeroTraceIds() {
        assertThatThrownBy(() -> TraceId.of("0123456789ABCDEF0123456789ABCDEF"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TraceId.of("00000000000000000000000000000000"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TraceId.of("short"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
