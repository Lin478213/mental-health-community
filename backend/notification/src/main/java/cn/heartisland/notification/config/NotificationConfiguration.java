package cn.heartisland.notification.config;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.scheduling.outbox.OutboxEventPublisher;
import cn.heartisland.notification.service.NotificationService;
import cn.heartisland.notification.service.NotificationOutboxPublisher;
import cn.heartisland.notification.controller.NotificationController;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.util.function.LongSupplier;

@AutoConfiguration
public class NotificationConfiguration {
    @Bean
    LongSupplier notificationIdGenerator() {
        return () -> DefaultIdentifierGenerator.getInstance().nextId(null);
    }

    @Bean
    NotificationService notificationService(JdbcTemplate jdbc, LongSupplier notificationIdGenerator,
                                            ObjectMapper objectMapper, SimpMessagingTemplate messaging,
                                            TraceContextView traceContext) {
        return new NotificationService(jdbc, notificationIdGenerator, objectMapper, messaging, traceContext);
    }

    @Bean
    OutboxEventPublisher notificationOutboxPublisher(NotificationService notifications) {
        return new NotificationOutboxPublisher(notifications);
    }

    @Bean
    NotificationController notificationController(NotificationService notifications, TraceContextView traceContext) {
        return new NotificationController(notifications, traceContext);
    }
}
