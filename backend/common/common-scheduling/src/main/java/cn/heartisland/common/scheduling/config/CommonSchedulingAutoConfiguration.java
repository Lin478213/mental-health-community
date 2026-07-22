package cn.heartisland.common.scheduling.config;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.persistence.outbox.OutboxDispatcher;
import cn.heartisland.common.redis.lock.DistributedLock;
import cn.heartisland.common.scheduling.outbox.OutboxDispatchTask;
import cn.heartisland.common.scheduling.outbox.OutboxEventPublisher;
import cn.heartisland.common.scheduling.outbox.OutboxPublishedCleanupTask;
import cn.heartisland.common.scheduling.repository.JdbcScheduledTaskRunRepository;
import cn.heartisland.common.scheduling.repository.ScheduledTaskRunRepository;
import cn.heartisland.common.scheduling.service.ScheduledTask;
import cn.heartisland.common.scheduling.service.ScheduledTaskExecutor;
import cn.heartisland.common.scheduling.service.ScheduledTaskRegistry;
import io.micrometer.tracing.Tracer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.util.Optional;

@AutoConfiguration
@AutoConfigureAfter(name = {
        "cn.heartisland.common.persistence.config.CommonPersistenceAutoConfiguration",
        "cn.heartisland.common.redis.config.CommonRedisAutoConfiguration",
        "cn.heartisland.common.log.config.CommonLogAutoConfiguration"
})
@ConditionalOnClass(JdbcTemplate.class)
@EnableConfigurationProperties(CommonSchedulingProperties.class)
public class CommonSchedulingAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ScheduledTaskRunRepository scheduledTaskRunRepository(JdbcTemplate jdbcTemplate) {
        return new JdbcScheduledTaskRunRepository(jdbcTemplate);
    }

    @Bean
    @ConditionalOnMissingBean
    public ScheduledTaskRegistry scheduledTaskRegistry(ObjectProvider<ScheduledTask> tasks) {
        return new ScheduledTaskRegistry(tasks.orderedStream().toList());
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({DistributedLock.class, TraceContextView.class})
    public ScheduledTaskExecutor scheduledTaskExecutor(ScheduledTaskRegistry registry,
                                                       ScheduledTaskRunRepository runRepository,
                                                       DistributedLock distributedLock,
                                                       CommonSchedulingProperties properties,
                                                       TraceContextView traceContext,
                                                       ObjectProvider<Tracer> tracer,
                                                       ObjectProvider<Clock> clock) {
        return new ScheduledTaskExecutor(registry, runRepository, distributedLock, properties,
                traceContext, Optional.ofNullable(tracer.getIfAvailable()), clock.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    @ConditionalOnMissingBean(name = "outboxDispatchTask")
    @ConditionalOnBean({OutboxDispatcher.class, OutboxEventPublisher.class, TraceContextView.class})
    @ConditionalOnProperty(prefix = "heart-island.scheduling.outbox", name = "enabled", havingValue = "true", matchIfMissing = true)
    public ScheduledTask outboxDispatchTask(OutboxDispatcher dispatcher,
                                            OutboxEventPublisher publisher,
                                            TraceContextView traceContext,
                                            CommonSchedulingProperties properties) {
        return new OutboxDispatchTask(dispatcher, publisher, traceContext, properties);
    }

    @Bean
    @ConditionalOnMissingBean(name = "outboxPublishedCleanupTask")
    @ConditionalOnBean(OutboxDispatcher.class)
    public ScheduledTask outboxPublishedCleanupTask(OutboxDispatcher dispatcher,
                                                   CommonSchedulingProperties properties) {
        return new OutboxPublishedCleanupTask(dispatcher, properties);
    }
}
