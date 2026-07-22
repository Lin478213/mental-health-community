package cn.heartisland.common.scheduling.service;

import cn.heartisland.common.scheduling.model.TaskRunContext;
import cn.heartisland.common.scheduling.model.TaskRunResult;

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
