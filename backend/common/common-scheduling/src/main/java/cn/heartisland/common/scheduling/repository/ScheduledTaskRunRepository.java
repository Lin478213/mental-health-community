package cn.heartisland.common.scheduling.repository;

import cn.heartisland.common.scheduling.entity.TaskRunRecord;
import cn.heartisland.common.scheduling.entity.TaskRunStatus;
import cn.heartisland.common.scheduling.entity.TaskTriggerType;

import java.time.Instant;
import java.util.Optional;

public interface ScheduledTaskRunRepository {

    TaskRunRecord insertRunning(String runId, String taskId, TaskTriggerType triggerType,
                                int maxAttempts, String lockKey, String lockOwner,
                                String traceId, Instant startedAt);

    TaskRunRecord insertSkippedLocked(String runId, String taskId, TaskTriggerType triggerType,
                                      String lockKey, String traceId, Instant startedAt);

    TaskRunRecord markFinished(String runId, TaskRunStatus status, int attempts,
                               int processedCount, String errorCode, String errorMessage);

    Optional<TaskRunRecord> findById(String runId);
}
