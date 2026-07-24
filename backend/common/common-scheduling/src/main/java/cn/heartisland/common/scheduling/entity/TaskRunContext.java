package cn.heartisland.common.scheduling.entity;

import java.time.Instant;

public record TaskRunContext(
        String runId,
        String taskId,
        TaskTriggerType triggerType,
        Instant startedAt,
        String traceId
) {
}
