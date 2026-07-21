package cn.heartisland.common.core.trace;

import java.util.Optional;

public interface TraceContextView {

    Optional<TraceId> currentTraceId();

    default TraceId requireTraceId() {
        return currentTraceId().orElseThrow(() -> new IllegalStateException("no trace context is active"));
    }
}
