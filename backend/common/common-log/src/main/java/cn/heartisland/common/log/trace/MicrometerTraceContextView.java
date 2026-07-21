package cn.heartisland.common.log.trace;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;

import java.util.Optional;

public final class MicrometerTraceContextView implements TraceContextView {
    private final Tracer tracer;

    public MicrometerTraceContextView(Tracer tracer) { this.tracer = tracer; }

    @Override
    public Optional<TraceId> currentTraceId() {
        Span span = tracer.currentSpan();
        return span == null ? Optional.empty() : Optional.of(TraceId.of(span.context().traceId()));
    }
}
