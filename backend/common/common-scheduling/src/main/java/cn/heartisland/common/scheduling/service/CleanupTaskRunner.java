package cn.heartisland.common.scheduling.service;

import cn.heartisland.common.scheduling.entity.TaskRunContext;
import cn.heartisland.common.scheduling.entity.TaskRunResult;

import java.time.Clock;
import java.time.Duration;

public class CleanupTaskRunner {
    private final Clock clock;
    private final Duration retention;
    private final int batchSize;

    public CleanupTaskRunner(Clock clock, Duration retention, int batchSize) {
        if (retention == null || retention.isNegative()) {
            throw new IllegalArgumentException("retention must not be negative");
        }
        if (batchSize < 1) {
            throw new IllegalArgumentException("batchSize must be positive");
        }
        this.clock = clock;
        this.retention = retention;
        this.batchSize = batchSize;
    }

    public TaskRunResult run(CleanupTask task, TaskRunContext context) {
        int deleted = 0;
        String cursor = null;
        var cutoff = clock.instant().minus(retention);
        while (true) {
            var result = task.cleanup(cutoff, cursor, batchSize);
            deleted += result.deletedCount();
            cursor = result.nextCursor();
            if (!result.hasMore()) {
                return TaskRunResult.processed(deleted);
            }
        }
    }
}
