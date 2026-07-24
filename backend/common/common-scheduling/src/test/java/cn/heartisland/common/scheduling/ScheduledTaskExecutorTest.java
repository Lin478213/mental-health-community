package cn.heartisland.common.scheduling;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.redis.lock.LocalMutexLock;
import cn.heartisland.common.scheduling.config.CommonSchedulingProperties;
import cn.heartisland.common.scheduling.entity.TaskRunRecord;
import cn.heartisland.common.scheduling.entity.TaskRunStatus;
import cn.heartisland.common.scheduling.entity.TaskTriggerType;
import cn.heartisland.common.scheduling.repository.ScheduledTaskRunRepository;
import cn.heartisland.common.scheduling.service.ScheduledTask;
import cn.heartisland.common.scheduling.service.ScheduledTaskExecutor;
import cn.heartisland.common.scheduling.service.ScheduledTaskRegistry;
import cn.heartisland.common.scheduling.entity.TaskRunContext;
import cn.heartisland.common.scheduling.entity.TaskRunResult;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class ScheduledTaskExecutorTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-07-22T17:00:00Z"), ZoneOffset.UTC);
    private static final TraceId TRACE_ID = TraceId.of("11111111111111111111111111111111");

    @Test
    void lockHeldSkipsExecutionAndRecordsTrace() {
        var props = new CommonSchedulingProperties();
        props.setRetryBackoff(java.time.Duration.ZERO);
        var lock = new LocalMutexLock(10);
        lock.tryLock(props.getLockPrefix() + ":probe.task", props.getDefaultLockTtl()).orElseThrow();
        var repo = new InMemoryRunRepository();
        var executed = new AtomicInteger();
        var executor = executor(repo, lock, props, new ProbeTask("probe.task", executed, 1));

        TaskRunRecord record = executor.run("probe.task", TaskTriggerType.TEST);

        assertThat(record.status()).isEqualTo(TaskRunStatus.SKIPPED_LOCKED);
        assertThat(record.traceId()).isEqualTo(TRACE_ID.value());
        assertThat(executed).hasValue(0);
    }

    @Test
    void retryExhaustionRecordsStableErrorCode() {
        var props = new CommonSchedulingProperties();
        props.setRetryBackoff(java.time.Duration.ZERO);
        props.setDefaultMaxAttempts(2);
        var repo = new InMemoryRunRepository();
        var attempts = new AtomicInteger();
        var executor = executor(repo, new LocalMutexLock(10), props, new ScheduledTask() {
            @Override
            public String taskId() {
                return "failing.task";
            }

            @Override
            public TaskRunResult run(TaskRunContext context) {
                attempts.incrementAndGet();
                throw new SchedulingException(SchedulingErrorCode.TASK_EXECUTION_FAILED, "boom");
            }
        });

        TaskRunRecord record = executor.run("failing.task", TaskTriggerType.TEST);

        assertThat(attempts).hasValue(2);
        assertThat(record.status()).isEqualTo(TaskRunStatus.FAILED);
        assertThat(record.attempts()).isEqualTo(2);
        assertThat(record.lastErrorCode()).isEqualTo(SchedulingErrorCode.TASK_EXECUTION_FAILED.code());
        assertThat(record.lastErrorMessage()).isEqualTo("boom");
    }

    @Test
    void successReleasesLockForNextRun() {
        var props = new CommonSchedulingProperties();
        props.setRetryBackoff(java.time.Duration.ZERO);
        var repo = new InMemoryRunRepository();
        var executed = new AtomicInteger();
        var executor = executor(repo, new LocalMutexLock(10), props, new ProbeTask("probe.task", executed, 3));

        TaskRunRecord first = executor.run("probe.task", TaskTriggerType.TEST);
        TaskRunRecord second = executor.run("probe.task", TaskTriggerType.TEST);

        assertThat(first.status()).isEqualTo(TaskRunStatus.SUCCESS);
        assertThat(second.status()).isEqualTo(TaskRunStatus.SUCCESS);
        assertThat(executed).hasValue(2);
    }

    private static ScheduledTaskExecutor executor(InMemoryRunRepository repo, LocalMutexLock lock,
                                                  CommonSchedulingProperties props, ScheduledTask task) {
        return new ScheduledTaskExecutor(
                new ScheduledTaskRegistry(java.util.List.of(task)),
                repo,
                lock,
                props,
                () -> Optional.of(TRACE_ID),
                Optional.empty(),
                CLOCK
        );
    }

    private record ProbeTask(String taskId, AtomicInteger executed, int processed) implements ScheduledTask {
        @Override
        public TaskRunResult run(TaskRunContext context) {
            executed.incrementAndGet();
            return TaskRunResult.processed(processed);
        }
    }

    private static final class InMemoryRunRepository implements ScheduledTaskRunRepository {
        private final ArrayList<TaskRunRecord> records = new ArrayList<>();

        @Override
        public TaskRunRecord insertRunning(String runId, String taskId, TaskTriggerType triggerType,
                                           int maxAttempts, String lockKey, String lockOwner,
                                           String traceId, Instant startedAt) {
            var record = new TaskRunRecord(runId, taskId, triggerType, TaskRunStatus.RUNNING,
                    0, maxAttempts, 0, lockKey, lockOwner, traceId, null, null, startedAt, null);
            records.add(record);
            return record;
        }

        @Override
        public TaskRunRecord insertSkippedLocked(String runId, String taskId, TaskTriggerType triggerType,
                                                 String lockKey, String traceId, Instant startedAt) {
            var record = new TaskRunRecord(runId, taskId, triggerType, TaskRunStatus.SKIPPED_LOCKED,
                    0, 0, 0, lockKey, null, traceId, null, null, startedAt, startedAt);
            records.add(record);
            return record;
        }

        @Override
        public TaskRunRecord markFinished(String runId, TaskRunStatus status, int attempts,
                                          int processedCount, String errorCode, String errorMessage) {
            TaskRunRecord current = findById(runId).orElseThrow();
            records.remove(current);
            var updated = new TaskRunRecord(runId, current.taskId(), current.triggerType(), status,
                    attempts, current.maxAttempts(), processedCount, current.lockKey(),
                    current.lockOwner(), current.traceId(), errorCode, errorMessage,
                    current.startedAt(), current.startedAt());
            records.add(updated);
            return updated;
        }

        @Override
        public Optional<TaskRunRecord> findById(String runId) {
            return records.stream().filter(record -> record.runId().equals(runId)).findFirst();
        }
    }
}
