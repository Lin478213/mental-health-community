package cn.heartisland.notification.service;

import cn.heartisland.common.persistence.outbox.OutboxEventRow;
import cn.heartisland.common.scheduling.outbox.OutboxEventPublisher;

public class NotificationOutboxPublisher implements OutboxEventPublisher {
    private final NotificationService notifications;

    public NotificationOutboxPublisher(NotificationService notifications) {
        this.notifications = notifications;
    }

    @Override
    public void publish(OutboxEventRow event) {
        notifications.consume(event);
    }
}
