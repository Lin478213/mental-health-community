package cn.heartisland.common.scheduling.outbox;

import cn.heartisland.common.persistence.outbox.OutboxDispatcher;
import cn.heartisland.common.scheduling.config.CommonSchedulingProperties;
import cn.heartisland.common.scheduling.entity.TaskRunContext;
import cn.heartisland.common.scheduling.entity.TaskRunResult;
import cn.heartisland.common.scheduling.service.ScheduledTask;

public class OutboxPublishedCleanupTask implements ScheduledTask {
    private final OutboxDispatcher dispatcher;
    private final CommonSchedulingProperties properties;

    public OutboxPublishedCleanupTask(OutboxDispatcher dispatcher, CommonSchedulingProperties properties) {
        this.dispatcher = dispatcher;
        this.properties = properties;
    }

    @Override
    public String taskId() {
        return properties.getOutbox().getCleanupTaskId();
    }

    @Override
    public TaskRunResult run(TaskRunContext context) {
        return TaskRunResult.processed(
                dispatcher.deletePublishedOlderThan(properties.getOutbox().getPublishedRetention()));
    }
}
