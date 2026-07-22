package cn.heartisland.common.scheduling.config;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.persistence.outbox.OutboxDispatcher;
import cn.heartisland.common.redis.lock.DistributedLock;
import cn.heartisland.common.redis.lock.LocalMutexLock;
import cn.heartisland.common.scheduling.outbox.OutboxEventPublisher;
import cn.heartisland.common.scheduling.service.ScheduledTask;
import cn.heartisland.common.scheduling.service.ScheduledTaskExecutor;
import cn.heartisland.common.scheduling.service.ScheduledTaskRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class CommonSchedulingAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    JdbcTemplateAutoConfiguration.class,
                    CommonSchedulingAutoConfiguration.class
            ))
            .withUserConfiguration(BaseBeans.class)
            .withBean(org.springframework.jdbc.core.JdbcTemplate.class, () -> mock(org.springframework.jdbc.core.JdbcTemplate.class));

    @Test
    void wiresExecutorWhenLockAndTraceContextExist() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(ScheduledTaskExecutor.class);
            assertThat(context).hasSingleBean(ScheduledTaskRegistry.class);
        });
    }

    @Test
    void backsOffOutboxDispatchTaskWhenDisabled() {
        contextRunner
                .withBean(OutboxDispatcher.class, () -> mock(OutboxDispatcher.class))
                .withBean(OutboxEventPublisher.class, () -> event -> { })
                .withPropertyValues("heart-island.scheduling.outbox.enabled=false")
                .run(context -> {
                    assertThat(context).hasSingleBean(ScheduledTaskExecutor.class);
                    assertThat(context.getBeansOfType(ScheduledTask.class))
                            .doesNotContainKey("outboxDispatchTask");
                    assertThat(context.getBeansOfType(ScheduledTask.class))
                            .containsKey("outboxPublishedCleanupTask");
                });
    }

    @Test
    void skipsExecutorWhenTraceContextMissing() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(CommonSchedulingAutoConfiguration.class))
                .withBean(org.springframework.jdbc.core.JdbcTemplate.class, () -> mock(org.springframework.jdbc.core.JdbcTemplate.class))
                .withBean(DistributedLock.class, () -> new LocalMutexLock(8))
                .run(context -> assertThat(context).doesNotHaveBean(ScheduledTaskExecutor.class));
    }

    @Configuration(proxyBeanMethods = false)
    static class BaseBeans {
        @Bean
        DistributedLock distributedLock() {
            return new LocalMutexLock(8);
        }

        @Bean
        TraceContextView traceContextView() {
            return () -> Optional.of(TraceId.of("1234567890abcdef1234567890abcdef"));
        }

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }
}
