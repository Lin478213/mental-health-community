package cn.heartisland.counseling.config;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.crypto.envelope.EnvelopeCryptoService;
import cn.heartisland.common.file.service.StoredFileService;
import cn.heartisland.common.log.audit.TransactionalAuditService;
import cn.heartisland.common.scheduling.service.ScheduledTask;
import cn.heartisland.counseling.service.CounselingService;
import cn.heartisland.counseling.service.ConsultationService;
import cn.heartisland.counseling.service.CounselorScheduleGenerationTask;
import cn.heartisland.counseling.web.CounselingController;
import cn.heartisland.counseling.web.ConsultationController;
import cn.heartisland.user.repository.UserRepository;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.function.LongSupplier;

@AutoConfiguration
@Import(CounselingWebSocketConfiguration.class)
public class CounselingConfiguration {
    @Bean
    LongSupplier counselingIdGenerator() {
        return () -> DefaultIdentifierGenerator.getInstance().nextId(null);
    }

    @Bean
    CounselingService counselingService(JdbcTemplate jdbc, LongSupplier counselingIdGenerator,
                                        EnvelopeCryptoService crypto, StoredFileService files,
                                        UserRepository users, TransactionalAuditService audit,
                                        TraceContextView traceContext) {
        return new CounselingService(jdbc, counselingIdGenerator, crypto, files, users, audit, traceContext);
    }

    @Bean
    ScheduledTask counselorScheduleGenerationTask(CounselingService counseling) {
        return new CounselorScheduleGenerationTask(counseling);
    }

    @Bean
    CounselingController counselingController(CounselingService counseling, TraceContextView traceContext) {
        return new CounselingController(counseling, traceContext);
    }

    @Bean
    ConsultationService consultationService(JdbcTemplate jdbc, LongSupplier counselingIdGenerator,
                                            EnvelopeCryptoService crypto, TransactionalAuditService audit,
                                            TraceContextView traceContext) {
        return new ConsultationService(jdbc, counselingIdGenerator, crypto, audit, traceContext);
    }

    @Bean
    ConsultationController consultationController(ConsultationService consultation, TraceContextView traceContext) {
        return new ConsultationController(consultation, traceContext);
    }
}
