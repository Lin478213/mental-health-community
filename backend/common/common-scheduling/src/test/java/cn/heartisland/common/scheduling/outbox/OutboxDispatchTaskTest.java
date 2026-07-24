package cn.heartisland.common.scheduling.outbox;

import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.persistence.outbox.OutboxDispatcher;
import cn.heartisland.common.persistence.outbox.OutboxEventRow;
import cn.heartisland.common.persistence.outbox.OutboxEventStatus;
import cn.heartisland.common.scheduling.SchedulingErrorCode;
import cn.heartisland.common.scheduling.config.CommonSchedulingProperties;
import cn.heartisland.common.scheduling.entity.TaskRunContext;
import cn.heartisland.common.scheduling.entity.TaskTriggerType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxDispatchTaskTest {
    private static final TraceId TRACE_ID = TraceId.of("33333333333333333333333333333333");

    @Test
    void publishesClaimedEventsAndMarksPublished() throws Exception {
        OutboxDispatcher dispatcher = mock(OutboxDispatcher.class);
        OutboxEventPublisher publisher = mock(OutboxEventPublisher.class);
        OutboxEventRow event = event("event-1");
        when(dispatcher.recoverStaleLeases()).thenReturn(1);
        when(dispatcher.claimPendingBatch("run-1")).thenReturn(List.of(event));
        when(dispatcher.markPublished("event-1", "run-1")).thenReturn(true);

        var result = task(dispatcher, publisher).run(context());

        assertThat(result.processedCount()).isEqualTo(2);
        verify(publisher).publish(event);
        verify(dispatcher).markPublished("event-1", "run-1");
    }

    @Test
    void failedPublishIsReturnedToOutboxRetryStateWithTraceId() throws Exception {
        OutboxDispatcher dispatcher = mock(OutboxDispatcher.class);
        OutboxEventPublisher publisher = mock(OutboxEventPublisher.class);
        OutboxEventRow event = event("event-2");
        when(dispatcher.claimPendingBatch("run-1")).thenReturn(List.of(event));
        doThrow(new IllegalStateException("downstream unavailable")).when(publisher).publish(event);

        var result = task(dispatcher, publisher).run(context());

        assertThat(result.processedCount()).isEqualTo(1);
        verify(dispatcher).markRetryOrFailed("event-2", "run-1",
                SchedulingErrorCode.OUTBOX_PUBLISH_FAILED.code(), TRACE_ID.value());
    }

    private static OutboxDispatchTask task(OutboxDispatcher dispatcher, OutboxEventPublisher publisher) {
        return new OutboxDispatchTask(dispatcher, publisher, () -> Optional.of(TRACE_ID), new CommonSchedulingProperties());
    }

    private static TaskRunContext context() {
        return new TaskRunContext("run-1", "outbox.dispatch", TaskTriggerType.TEST,
                Instant.parse("2026-07-22T17:00:00Z"), TRACE_ID.value());
    }

    private static OutboxEventRow event(String eventId) {
        return new OutboxEventRow(
                eventId,
                "key-" + eventId,
                "notification.created",
                "notification",
                "aggregate-1",
                1L,
                "00-" + TRACE_ID.value() + "-0123456789abcdef-01",
                1,
                Instant.parse("2026-07-22T16:59:00Z"),
                Instant.parse("2026-07-22T16:59:00Z"),
                OutboxEventStatus.PROCESSING,
                0,
                5,
                "run-1",
                Instant.parse("2026-07-22T17:00:00Z"),
                null,
                null,
                null,
                null
        );
    }
}
