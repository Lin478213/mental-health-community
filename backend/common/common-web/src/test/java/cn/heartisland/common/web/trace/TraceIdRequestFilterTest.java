package cn.heartisland.common.web.trace;

import cn.heartisland.common.core.trace.TraceId;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TraceIdRequestFilterTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";

    @Test
    void acceptsOnlyCanonicalW3cTraceparent() {
        String valid = "00-" + TRACE_ID + "-00f067aa0ba902b7-01";

        assertThat(TraceIdRequestFilter.sanitizeTraceparent(valid)).isEqualTo(valid);
        assertThat(TraceIdRequestFilter.sanitizeTraceparent(null)).isNull();
        assertThat(TraceIdRequestFilter.sanitizeTraceparent(
                "00-00000000000000000000000000000000-00f067aa0ba902b7-01"
        )).isNull();
        assertThat(TraceIdRequestFilter.sanitizeTraceparent(
                "00-" + TRACE_ID + "-0000000000000000-01"
        )).isNull();
        assertThat(TraceIdRequestFilter.sanitizeTraceparent(
                "00-4BF92F3577B34DA6A3CE929D0E0E4736-00f067aa0ba902b7-01"
        )).isNull();
    }

    @Test
    void writesCurrentTraceIdBeforeTheResponseIsCommitted() throws Exception {
        TraceIdRequestFilter filter = new TraceIdRequestFilter(
                () -> Optional.of(TraceId.of(TRACE_ID))
        );
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/test");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getHeader(TraceIdRequestFilter.X_TRACE_ID_HEADER)).isEqualTo(TRACE_ID);
    }
}
