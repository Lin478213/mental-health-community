package cn.heartisland.common.scheduling;

import cn.heartisland.common.scheduling.entity.CleanupResult;
import cn.heartisland.common.scheduling.entity.TaskRunContext;
import cn.heartisland.common.scheduling.entity.TaskTriggerType;
import cn.heartisland.common.scheduling.service.CleanupTask;
import cn.heartisland.common.scheduling.service.CleanupTaskRunner;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CleanupTaskRunnerTest {

    @Test
    void usesUtcCutoffStableCursorAndBatchLimit() {
        Clock clock = Clock.fixed(Instant.parse("2026-07-22T17:00:00Z"), ZoneOffset.UTC);
        var task = new CursorCleanupTask(List.of("a", "b", "c"));
        var runner = new CleanupTaskRunner(clock, Duration.ofDays(30), 2);

        var result = runner.run(task, new TaskRunContext("run-1", "cleanup.probe", TaskTriggerType.TEST,
                clock.instant(), "22222222222222222222222222222222"));

        assertThat(result.processedCount()).isEqualTo(3);
        assertThat(task.cutoffs).containsOnly(Instant.parse("2026-06-22T17:00:00Z"));
        assertThat(task.batchSizes).containsOnly(2);
        assertThat(task.cursors).containsExactly(null, "b");
    }

    private static final class CursorCleanupTask implements CleanupTask {
        private final List<String> ids;
        private final List<Instant> cutoffs = new ArrayList<>();
        private final List<String> cursors = new ArrayList<>();
        private final List<Integer> batchSizes = new ArrayList<>();

        private CursorCleanupTask(List<String> ids) {
            this.ids = ids;
        }

        @Override
        public String taskId() {
            return "cleanup.probe";
        }

        @Override
        public Duration retention() {
            return Duration.ofDays(30);
        }

        @Override
        public CleanupResult cleanup(Instant cutoff, String afterId, int batchSize) {
            cutoffs.add(cutoff);
            cursors.add(afterId);
            batchSizes.add(batchSize);
            int start = afterId == null ? 0 : ids.indexOf(afterId) + 1;
            int end = Math.min(start + batchSize, ids.size());
            int deleted = Math.max(0, end - start);
            String next = deleted == 0 ? afterId : ids.get(end - 1);
            return new CleanupResult(deleted, next, end < ids.size());
        }
    }
}
