package cn.heartisland.moderation.config;

import cn.heartisland.common.log.audit.TransactionalAuditService;
import cn.heartisland.common.crypto.envelope.EnvelopeCryptoService;
import cn.heartisland.common.security.token.ReauthTokenService;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.moderation.service.ModerationService;
import cn.heartisland.moderation.controller.ModerationController;
import cn.heartisland.user.service.RefreshSessionService;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.function.LongSupplier;

@AutoConfiguration
public class ModerationConfiguration {
    @Bean
    LongSupplier moderationIdGenerator() {
        return () -> DefaultIdentifierGenerator.getInstance().nextId(null);
    }

    @Bean
    ModerationService moderationService(JdbcTemplate jdbc, LongSupplier moderationIdGenerator,
                                        TransactionalAuditService audit, TraceContextView traceContext,
                                        RefreshSessionService sessions, EnvelopeCryptoService crypto,
                                        ReauthTokenService reauthTokens) {
        return new ModerationService(jdbc, moderationIdGenerator, audit, traceContext, sessions, crypto, reauthTokens);
    }

    @Bean
    ModerationController moderationController(ModerationService moderation, TraceContextView traceContext) {
        return new ModerationController(moderation, traceContext);
    }
}
