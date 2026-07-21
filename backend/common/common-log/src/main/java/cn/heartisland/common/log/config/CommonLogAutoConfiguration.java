package cn.heartisland.common.log.config;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.log.audit.AuditWriter;
import cn.heartisland.common.log.audit.JdbcAuditWriter;
import cn.heartisland.common.log.audit.TransactionalAuditService;
import cn.heartisland.common.log.context.TraceMdcTaskDecorator;
import cn.heartisland.common.log.trace.MicrometerTraceContextView;
import io.micrometer.tracing.CurrentTraceContext;
import io.micrometer.tracing.Tracer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcOperations;

/**
 * Auto-configuration surfaced through
 * {@code META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports}.
 *
 * <p>Wires the W3C trace context view backed by Micrometer + the OpenTelemetry bridge (the
 * bridge is pulled in via Spring Boot's auto-configuration once the artifact is on the
 * classpath), the JDBC audit writer, the transactional audit service with both
 * same-transaction and independent (REQUIRES_NEW) write paths, and the
 * {@link TraceMdcTaskDecorator} that propagates MDC + trace context across async tasks.
 *
 * <p>Autoconfig ordering is explicit: {@code @AutoConfigureAfter} on the tracing and JDBC
 * auto-configurations ensures {@link JdbcOperations} and {@link Tracer} are already
 * registered before our beans wire. Beans here use plain bean wiring (not {@code @ConditionalOnBean})
 * because the conditions can race with deferred auto-config evaluation; Spring's regular
 * dependency resolution already produces a clear message if a required collaborator is missing.
 */
@AutoConfiguration
@AutoConfigureAfter(
        value = JdbcTemplateAutoConfiguration.class,
        name = "org.springframework.boot.actuate.autoconfigure.tracing.MicrometerTracingAutoConfiguration"
)
@ConditionalOnClass({Tracer.class, CurrentTraceContext.class})
public class CommonLogAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(CommonLogAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean(TraceContextView.class)
    public TraceContextView micrometerTraceContextView(Tracer tracer) {
        return new MicrometerTraceContextView(tracer);
    }

    @Bean
    @ConditionalOnMissingBean
    public JdbcAuditWriter jdbcAuditWriter(JdbcOperations jdbc) {
        return new JdbcAuditWriter(jdbc);
    }

    @Bean
    @ConditionalOnMissingBean
    public TransactionalAuditService transactionalAuditService(AuditWriter writer) {
        return new TransactionalAuditService(writer);
    }

    @Bean
    @ConditionalOnMissingBean
    public TraceMdcTaskDecorator traceMdcTaskDecorator(CurrentTraceContext currentTraceContext) {
        return new TraceMdcTaskDecorator(currentTraceContext);
    }
}