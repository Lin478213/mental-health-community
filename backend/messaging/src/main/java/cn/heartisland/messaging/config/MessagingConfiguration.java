package cn.heartisland.messaging.config;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.log.audit.TransactionalAuditService;
import cn.heartisland.messaging.service.MessagingService;
import cn.heartisland.messaging.web.MessagingController;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.function.LongSupplier;

@AutoConfiguration
public class MessagingConfiguration {
    @Bean
    LongSupplier messagingIdGenerator() {
        return () -> DefaultIdentifierGenerator.getInstance().nextId(null);
    }

    @Bean
    MessagingService messagingService(JdbcTemplate jdbc, LongSupplier messagingIdGenerator,
                                      TransactionalAuditService audit, TraceContextView traceContext) {
        return new MessagingService(jdbc, messagingIdGenerator, audit, traceContext);
    }

    @Bean
    MessagingController messagingController(MessagingService messaging, TraceContextView traceContext) {
        return new MessagingController(messaging, traceContext);
    }
}
