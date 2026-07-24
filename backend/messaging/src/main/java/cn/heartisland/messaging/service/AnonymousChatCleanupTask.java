package cn.heartisland.messaging.service;

import cn.heartisland.common.scheduling.entity.CleanupResult;
import cn.heartisland.common.scheduling.entity.TaskRunContext;
import cn.heartisland.common.scheduling.entity.TaskRunResult;
import cn.heartisland.common.scheduling.service.CleanupTask;

import java.time.Duration;
import java.time.Instant;

public class AnonymousChatCleanupTask implements CleanupTask {
    private final AnonymousMessagingService messaging;

    public AnonymousChatCleanupTask(AnonymousMessagingService messaging) {
        this.messaging = messaging;
    }

    @Override
    public String taskId() { return "anonymous-chat.cleanup"; }

    @Override
    public Duration retention() { return Duration.ofDays(30); }

    @Override
    public CleanupResult cleanup(Instant cutoff, String afterId, int batchSize) {
        return messaging.cleanup(cutoff, afterId, batchSize);
    }
}
