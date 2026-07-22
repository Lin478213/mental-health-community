package cn.heartisland.common.scheduling.outbox;

import cn.heartisland.common.persistence.outbox.OutboxEventRow;

public interface OutboxEventPublisher {

    void publish(OutboxEventRow event) throws Exception;
}
