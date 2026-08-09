package cn.heartisland.assessment.config;

import cn.heartisland.assessment.controller.AssessmentController;
import cn.heartisland.assessment.service.AssessmentInterpretationDispatcher;
import cn.heartisland.assessment.service.AssessmentService;
import cn.heartisland.assessment.service.DeepSeekInterpretationClient;
import cn.heartisland.assessment.service.InterpretationClient;
import cn.heartisland.assessment.service.ScaleCatalog;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.crypto.envelope.EnvelopeCryptoService;
import cn.heartisland.common.log.audit.TransactionalAuditService;
import cn.heartisland.common.redis.ratelimit.RateLimiter;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.LongSupplier;

@AutoConfiguration
@EnableConfigurationProperties(AssessmentProperties.class)
public class AssessmentConfiguration {
    @Bean
    LongSupplier assessmentIdGenerator() {
        return () -> DefaultIdentifierGenerator.getInstance().nextId(null);
    }

    @Bean
    ScaleCatalog assessmentScaleCatalog() {
        return new ScaleCatalog();
    }

    @Bean
    InterpretationClient assessmentInterpretationClient(AssessmentProperties properties, ObjectMapper objectMapper) {
        return new DeepSeekInterpretationClient(properties, objectMapper);
    }

    @Bean
    AssessmentService assessmentService(JdbcTemplate jdbc, LongSupplier assessmentIdGenerator,
                                        ScaleCatalog assessmentScaleCatalog, EnvelopeCryptoService crypto,
                                        ObjectMapper objectMapper, InterpretationClient assessmentInterpretationClient,
                                        RateLimiter rateLimiter, TransactionalAuditService auditService,
                                        TraceContextView traceContext, PlatformTransactionManager transactionManager) {
        return new AssessmentService(jdbc, assessmentIdGenerator, assessmentScaleCatalog, crypto, objectMapper,
                assessmentInterpretationClient, rateLimiter, auditService, traceContext,
                new TransactionTemplate(transactionManager));
    }

    @Bean
    AsyncTaskExecutor assessmentInterpretationTaskExecutor(
            ObjectProvider<cn.heartisland.common.log.context.TraceMdcTaskDecorator> taskDecorator) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("assessment-ai-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(20);
        taskDecorator.ifAvailable(executor::setTaskDecorator);
        return executor;
    }

    @Bean
    AssessmentInterpretationDispatcher assessmentInterpretationDispatcher(
            AssessmentService assessmentService,
            @Qualifier("assessmentInterpretationTaskExecutor") AsyncTaskExecutor executor) {
        return new AssessmentInterpretationDispatcher(assessmentService, executor);
    }

    @Bean
    AssessmentController assessmentController(AssessmentService assessmentService,
                                              AssessmentInterpretationDispatcher interpretationDispatcher,
                                              TraceContextView traceContext) {
        return new AssessmentController(assessmentService, interpretationDispatcher, traceContext);
    }
}
