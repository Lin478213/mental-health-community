package cn.heartisland.common.scheduling.model;

import java.time.Instant;

public record TaskRunRecord(
        String runId,
        String taskId,
        TaskTriggerType triggerType,
        TaskRunStatus status,
        int attempts,
        int maxAttempts,
        int processedCount,
        String lockKey,
        String lockOwner,
        String traceId,
        String lastErrorCode,
        String lastErrorMessage,
        Instant startedAt,
        Instant finishedAt
) {
}
