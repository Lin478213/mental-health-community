package cn.heartisland.community.config;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.crypto.envelope.EnvelopeCryptoService;
import cn.heartisland.common.file.service.StoredFileService;
import cn.heartisland.common.log.audit.TransactionalAuditService;
import cn.heartisland.common.security.config.CommonSecurityProperties;
import cn.heartisland.community.service.CommunityService;
import cn.heartisland.community.controller.CommunityController;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.function.LongSupplier;

@AutoConfiguration
public class CommunityConfiguration {
    @Bean
    LongSupplier communityIdGenerator() {
        return () -> DefaultIdentifierGenerator.getInstance().nextId(null);
    }

    @Bean
    CommunityService communityService(JdbcTemplate jdbc, LongSupplier communityIdGenerator,
                                      EnvelopeCryptoService crypto, StoredFileService storedFiles,
                                      CommonSecurityProperties securityProperties,
                                      TransactionalAuditService auditService, TraceContextView traceContext,
                                      org.springframework.context.ApplicationEventPublisher events) {
        return new CommunityService(jdbc, communityIdGenerator, crypto, storedFiles, securityProperties, auditService, traceContext, events);
    }

    @Bean
    CommunityController communityController(CommunityService community, cn.heartisland.common.file.service.StoredFileService storedFiles,
                                             TraceContextView traceContext) {
        return new CommunityController(community, storedFiles, traceContext);
    }
}
