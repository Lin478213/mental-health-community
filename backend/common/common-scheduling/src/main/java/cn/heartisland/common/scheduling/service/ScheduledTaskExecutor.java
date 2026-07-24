package cn.heartisland.common.scheduling.service;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.redis.lock.DistributedLock;
import cn.heartisland.common.redis.lock.LockHandle;
import cn.heartisland.common.scheduling.SchedulingErrorCode;
import cn.heartisland.common.scheduling.SchedulingException;
import cn.heartisland.common.scheduling.config.CommonSchedulingProperties;
import cn.heartisland.common.scheduling.entity.TaskRunContext;
import cn.heartisland.common.scheduling.entity.TaskRunRecord;
import cn.heartisland.common.scheduling.entity.TaskRunResult;
import cn.heartisland.common.scheduling.entity.TaskRunStatus;
import cn.heartisland.common.scheduling.entity.TaskTriggerType;
import cn.heartisland.common.scheduling.repository.ScheduledTaskRunRepository;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public class ScheduledTaskExecutor {
    private final ScheduledTaskRegistry registry;
    private final ScheduledTaskRunRepository runRepository;
    private final DistributedLock distributedLock;
    private final CommonSchedulingProperties properties;
    private final TraceContextView traceContext;
    private final Optional<Tracer> tracer;
    private final Clock clock;

    public ScheduledTaskExecutor(ScheduledTaskRegistry registry,
                                 ScheduledTaskRunRepository runRepository,
                                 DistributedLock distributedLock,
                                 CommonSchedulingProperties properties,
                                 TraceContextView traceContext,
                                 Optional<Tracer> tracer,
                                 Clock clock) {
        this.registry = registry;
        this.runRepository = runRepository;
        this.distributedLock = distributedLock;
        this.properties = properties;
        this.traceContext = traceContext;
        this.tracer = tracer;
        this.clock = clock;
    }

    public TaskRunRecord run(String taskId, TaskTriggerType triggerType) {
        ScheduledTask task = registry.getRequired(taskId);
        String runId = UUID.randomUUID().toString();
        Instant startedAt = clock.instant();
        String lockKey = properties.getLockPrefix() + ":" + task.taskId();
        Duration ttl = task.lockTtl() != null ? task.lockTtl() : properties.getDefaultLockTtl();
        Optional<LockHandle> lock = distributedLock.tryLock(lockKey, ttl);
        String traceId = currentTraceId();
        if (lock.isEmpty()) {
            return runRepository.insertSkippedLocked(runId, task.taskId(), triggerType, lockKey, traceId, startedAt);
        }
        LockHandle handle = lock.get();
        int maxAttempts = task.maxAttempts() > 0 ? task.maxAttempts() : properties.getDefaultMaxAttempts();
        runRepository.insertRunning(runId, task.taskId(), triggerType, maxAttempts, lockKey, handle.owner(), traceId, startedAt);
        try {
            return runWithSpan(task, runId, triggerType, startedAt, maxAttempts);
        } finally {
            distributedLock.release(handle);
        }
    }

    public TaskRunRecord rerun(String taskId) {
        return run(taskId, TaskTriggerType.MANUAL);
    }

    private TaskRunRecord runWithSpan(ScheduledTask task, String runId, TaskTriggerType triggerType,
                                      Instant startedAt, int maxAttempts) {
        Optional<Span> span = tracer.map(t -> t.nextSpan().name("scheduled." + task.taskId()).start());
        try {
            if (span.isPresent() && tracer.isPresent()) {
                try (Tracer.SpanInScope ignored = tracer.get().withSpan(span.get())) {
                    return runAttempts(task, runId, triggerType, startedAt, maxAttempts);
                }
            }
            return runAttempts(task, runId, triggerType, startedAt, maxAttempts);
        } finally {
            span.ifPresent(Span::end);
        }
    }

    private TaskRunRecord runAttempts(ScheduledTask task, String runId, TaskTriggerType triggerType,
                                      Instant startedAt, int maxAttempts) {
        Throwable last = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                TaskRunContext context = new TaskRunContext(runId, task.taskId(), triggerType, startedAt, currentTraceId());
                TaskRunResult result = task.run(context);
                int processed = result == null ? 0 : result.processedCount();
                return runRepository.markFinished(runId, TaskRunStatus.SUCCESS, attempt, processed, null, null);
            } catch (Exception e) {
                last = e;
                tracer.ifPresent(t -> {
                    Span span = t.currentSpan();
                    if (span != null) span.error(e);
                });
                if (attempt < maxAttempts && !properties.getRetryBackoff().isZero() && !properties.getRetryBackoff().isNegative()) {
                    sleep(properties.getRetryBackoff());
                }
            }
        }
        String errorCode = last instanceof SchedulingException se
                ? se.errorCode().code()
                : SchedulingErrorCode.TASK_EXECUTION_FAILED.code();
        return runRepository.markFinished(runId, TaskRunStatus.FAILED, maxAttempts, 0, errorCode,
                last == null ? null : last.getMessage());
    }

    private void sleep(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SchedulingException(SchedulingErrorCode.TASK_EXECUTION_FAILED, "scheduled task retry interrupted", e);
        }
    }

    private String currentTraceId() {
        return traceContext.currentTraceId().map(traceId -> traceId.value()).orElse(null);
    }
}
