package cn.heartisland.common.log.trace;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MicrometerTraceContextViewTest {
    @Test void readsCurrentMicrometerTrace() {
        Tracer tracer = mock(Tracer.class); Span span = mock(Span.class); TraceContext context = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span); when(span.context()).thenReturn(context);
        when(context.traceId()).thenReturn("0123456789abcdef0123456789abcdef");
        assertThat(new MicrometerTraceContextView(tracer).requireTraceId().value())
                .isEqualTo("0123456789abcdef0123456789abcdef");
    }
    @Test void isEmptyOutsideASpan() {
        Tracer tracer = mock(Tracer.class);
        assertThat(new MicrometerTraceContextView(tracer).currentTraceId()).isEmpty();
    }
}
