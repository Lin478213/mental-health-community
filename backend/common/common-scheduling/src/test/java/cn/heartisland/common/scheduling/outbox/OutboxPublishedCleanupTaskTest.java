package cn.heartisland.common.scheduling.outbox;

import cn.heartisland.common.persistence.outbox.OutboxDispatcher;
import cn.heartisland.common.scheduling.config.CommonSchedulingProperties;
import cn.heartisland.common.scheduling.entity.TaskRunContext;
import cn.heartisland.common.scheduling.entity.TaskTriggerType;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxPublishedCleanupTaskTest {

    @Test
    void deletesPublishedRowsUsingConfiguredRetention() {
        OutboxDispatcher dispatcher = mock(OutboxDispatcher.class);
        var props = new CommonSchedulingProperties();
        props.getOutbox().setPublishedRetention(Duration.ofDays(9));
        when(dispatcher.deletePublishedOlderThan(Duration.ofDays(9))).thenReturn(4);

        var result = new OutboxPublishedCleanupTask(dispatcher, props)
                .run(new TaskRunContext("run-1", "outbox.cleanup-published", TaskTriggerType.TEST,
                        Instant.parse("2026-07-22T17:00:00Z"), null));

        assertThat(result.processedCount()).isEqualTo(4);
        verify(dispatcher).deletePublishedOlderThan(Duration.ofDays(9));
    }
}
