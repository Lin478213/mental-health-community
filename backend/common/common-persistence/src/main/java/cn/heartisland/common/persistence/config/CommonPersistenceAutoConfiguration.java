package cn.heartisland.common.persistence.config;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.persistence.audit.AuditActorProvider;
import cn.heartisland.common.persistence.audit.TraceAuditMetaObjectHandler;
import cn.heartisland.common.persistence.outbox.JdbcOutboxEventMapper;
import cn.heartisland.common.persistence.outbox.OutboxDispatcher;
import cn.heartisland.common.persistence.outbox.OutboxEventMapper;
import cn.heartisland.common.persistence.outbox.OutboxProperties;
import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.BlockAttackInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

/**
 * Auto-configuration surfaced through
 * {@code META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports}.
 *
 * <p>Boots MyBatis-Plus interceptors, the {@link TraceAuditMetaObjectHandler} that fills
 * audit fields and trace ids, and the outbox dispatcher backed by
 * {@link JdbcOutboxEventMapper}. The configuration is conditional on
 * {@link JdbcTemplate} so that test slices without a datasource can opt out cleanly.
 *
 * <p>The audit handler is created only when {@link AuditActorProvider} and {@link Clock}
 * are available; modules that do not configure them (e.g. the outbox dispatcher test slice)
 * can still receive the interceptors and dispatcher without a duplicate handler. Callers may
 * also provide their own {@link MetaObjectHandler} bean to win the conditional.
 */
@AutoConfiguration
@EnableConfigurationProperties(OutboxProperties.class)
@ConditionalOnClass(JdbcTemplate.class)
public class CommonPersistenceAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(CommonPersistenceAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
        interceptor.addInnerInterceptor(new BlockAttackInnerInterceptor());
        return interceptor;
    }

    @Bean
    @ConditionalOnMissingBean(MetaObjectHandler.class)
    @ConditionalOnBean({AuditActorProvider.class, Clock.class, TraceContextView.class})
    public MetaObjectHandler traceAuditMetaObjectHandler(
            TraceContextView traceContext,
            AuditActorProvider actorProvider,
            Clock auditClock
    ) {
        return new TraceAuditMetaObjectHandler(traceContext, actorProvider, auditClock);
    }

    @Bean
    @ConditionalOnMissingBean
    public OutboxEventMapper outboxEventMapper(JdbcTemplate jdbcTemplate) {
        return new JdbcOutboxEventMapper(jdbcTemplate);
    }

    @Bean
    @ConditionalOnMissingBean
    public OutboxDispatcher outboxDispatcher(OutboxEventMapper mapper, OutboxProperties properties) {
        return new OutboxDispatcher(mapper, properties);
    }

    @PostConstruct
    void logAssembly() {
        log.debug("Heart Island common persistence auto-configuration applied");
    }
}