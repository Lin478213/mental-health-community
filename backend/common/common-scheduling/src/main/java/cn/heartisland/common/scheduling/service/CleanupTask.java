package cn.heartisland.common.scheduling.service;

import cn.heartisland.common.scheduling.entity.CleanupResult;
import cn.heartisland.common.scheduling.entity.TaskRunContext;
import cn.heartisland.common.scheduling.entity.TaskRunResult;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Framework-level cleanup contract. Business modules own the actual deletion predicates;
 * common-scheduling supplies UTC cutoff, stable cursor and retry/trace wrapping.
 */
public interface CleanupTask extends ScheduledTask {

    Duration retention();

    default int batchSize() {
        return 100;
    }

    CleanupResult cleanup(Instant cutoff, String afterId, int batchSize);

    @Override
    default TaskRunResult run(TaskRunContext context) {
        return new CleanupTaskRunner(Clock.systemUTC(), retention(), batchSize()).run(this, context);
    }
}
