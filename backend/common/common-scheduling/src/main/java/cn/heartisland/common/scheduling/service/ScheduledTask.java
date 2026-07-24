package cn.heartisland.common.scheduling.service;

import cn.heartisland.common.scheduling.entity.TaskRunContext;
import cn.heartisland.common.scheduling.entity.TaskRunResult;

import java.time.Duration;

public interface ScheduledTask {

    String taskId();

    TaskRunResult run(TaskRunContext context) throws Exception;

    default Duration lockTtl() {
        return null;
    }

    default int maxAttempts() {
        return 0;
    }
}
