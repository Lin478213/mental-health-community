package cn.heartisland.common.scheduling.outbox;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.persistence.outbox.OutboxDispatcher;
import cn.heartisland.common.scheduling.SchedulingErrorCode;
import cn.heartisland.common.scheduling.config.CommonSchedulingProperties;
import cn.heartisland.common.scheduling.entity.TaskRunContext;
import cn.heartisland.common.scheduling.entity.TaskRunResult;
import cn.heartisland.common.scheduling.service.ScheduledTask;

public class OutboxDispatchTask implements ScheduledTask {
    private final OutboxDispatcher dispatcher;
    private final OutboxEventPublisher publisher;
    private final TraceContextView traceContext;
    private final CommonSchedulingProperties properties;

    public OutboxDispatchTask(OutboxDispatcher dispatcher,
                              OutboxEventPublisher publisher,
                              TraceContextView traceContext,
                              CommonSchedulingProperties properties) {
        this.dispatcher = dispatcher;
        this.publisher = publisher;
        this.traceContext = traceContext;
        this.properties = properties;
    }

    @Override
    public String taskId() {
        return properties.getOutbox().getTaskId();
    }

    @Override
    public TaskRunResult run(TaskRunContext context) {
        int processed = dispatcher.recoverStaleLeases();
        var claimed = dispatcher.claimPendingBatch(context.runId());
        for (var event : claimed) {
            try {
                publisher.publish(event);
                if (dispatcher.markPublished(event.eventId(), context.runId())) {
                    processed++;
                }
            } catch (Exception e) {
                dispatcher.markRetryOrFailed(event.eventId(), context.runId(),
                        SchedulingErrorCode.OUTBOX_PUBLISH_FAILED.code(), currentTraceIdOrOriginal(event.traceparent()));
                processed++;
            }
        }
        return TaskRunResult.processed(processed);
    }

    private String currentTraceIdOrOriginal(String traceparent) {
        return traceContext.currentTraceId()
                .map(traceId -> traceId.value())
                .orElseGet(() -> traceIdFromTraceparent(traceparent));
    }

    private static String traceIdFromTraceparent(String traceparent) {
        if (traceparent == null || traceparent.length() < 55) {
            return null;
        }
        String candidate = traceparent.substring(3, 35);
        return candidate.matches("[0-9a-f]{32}") ? candidate : null;
    }
}
