package cn.heartisland.messaging.config;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.crypto.envelope.EnvelopeCryptoService;
import cn.heartisland.common.log.audit.TransactionalAuditService;
import cn.heartisland.common.security.config.CommonSecurityProperties;
import cn.heartisland.messaging.service.MessagingService;
import cn.heartisland.messaging.service.AnonymousChatCleanupTask;
import cn.heartisland.messaging.service.AnonymousMessagingService;
import cn.heartisland.messaging.controller.MessagingController;
import cn.heartisland.messaging.controller.MessagingStompController;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.function.LongSupplier;

@AutoConfiguration
@Import(MessagingWebSocketConfiguration.class)
public class MessagingConfiguration {
    @Bean
    LongSupplier messagingIdGenerator() {
        return () -> DefaultIdentifierGenerator.getInstance().nextId(null);
    }

    @Bean
    MessagingService messagingService(JdbcTemplate jdbc, LongSupplier messagingIdGenerator,
                                      TransactionalAuditService audit, TraceContextView traceContext,
                                      AnonymousMessagingService anonymousMessaging) {
        return new MessagingService(jdbc, messagingIdGenerator, audit, traceContext, anonymousMessaging);
    }

    @Bean
    AnonymousMessagingService anonymousMessagingService(JdbcTemplate jdbc, LongSupplier messagingIdGenerator,
                                                        EnvelopeCryptoService crypto, CommonSecurityProperties security,
                                                        TransactionalAuditService audit, TraceContextView traceContext) {
        return new AnonymousMessagingService(jdbc, messagingIdGenerator, crypto, security, audit, traceContext);
    }

    @Bean
    AnonymousChatCleanupTask anonymousChatCleanupTask(AnonymousMessagingService anonymousMessaging) {
        return new AnonymousChatCleanupTask(anonymousMessaging);
    }

    @Bean
    MessagingController messagingController(MessagingService messaging, AnonymousMessagingService anonymousMessaging,
                                            TraceContextView traceContext) {
        return new MessagingController(messaging, anonymousMessaging, traceContext);
    }

    @Bean
    MessagingStompController messagingStompController(MessagingService messaging,
                                                      AnonymousMessagingService anonymousMessaging,
                                                      TraceContextView traceContext,
                                                      org.springframework.messaging.simp.SimpMessagingTemplate broker) {
        return new MessagingStompController(messaging, anonymousMessaging, traceContext, broker);
    }
}
