package cn.heartisland.common.log.context;

import io.micrometer.tracing.CurrentTraceContext;
import org.slf4j.MDC;
import org.springframework.core.task.TaskDecorator;

import java.util.Map;

public final class TraceMdcTaskDecorator implements TaskDecorator {
    private final CurrentTraceContext traceContext;

    public TraceMdcTaskDecorator(CurrentTraceContext traceContext) { this.traceContext = traceContext; }

    @Override
    public Runnable decorate(Runnable task) {
        Map<String, String> capturedMdc = MDC.getCopyOfContextMap();
        Runnable traced = traceContext.wrap(task);
        return () -> {
            Map<String, String> previous = MDC.getCopyOfContextMap();
            try {
                if (capturedMdc == null) MDC.clear(); else MDC.setContextMap(capturedMdc);
                traced.run();
            } finally {
                if (previous == null) MDC.clear(); else MDC.setContextMap(previous);
            }
        };
    }
}
