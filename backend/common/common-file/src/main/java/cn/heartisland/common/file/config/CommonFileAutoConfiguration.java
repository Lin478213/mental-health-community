package cn.heartisland.common.file.config;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.crypto.envelope.EnvelopeCryptoService;
import cn.heartisland.common.file.access.FileAccessPolicy;
import cn.heartisland.common.file.repository.JdbcStoredFileRepository;
import cn.heartisland.common.file.repository.StoredFileRepository;
import cn.heartisland.common.file.service.StoredFileService;
import cn.heartisland.common.file.storage.LocalFileStorage;
import cn.heartisland.common.file.validation.FilePolicyValidator;
import cn.heartisland.common.persistence.audit.AuditActorProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.file.Path;
import java.time.Clock;

@AutoConfiguration
@AutoConfigureAfter(name = {
        "org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration",
        "cn.heartisland.common.crypto.config.CommonCryptoAutoConfiguration",
        "cn.heartisland.common.persistence.config.CommonPersistenceAutoConfiguration"
})
@ConditionalOnClass({JdbcTemplate.class, EnvelopeCryptoService.class})
@EnableConfigurationProperties(CommonFileProperties.class)
public class CommonFileAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public FilePolicyValidator filePolicyValidator(CommonFileProperties properties) {
        return new FilePolicyValidator(properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public LocalFileStorage localFileStorage(CommonFileProperties properties, Environment environment) {
        Path root = environment.containsProperty("heart-island.file.storage-root")
                ? properties.getStorageRoot()
                : Path.of(environment.getProperty("heart-island.storage-root", properties.getStorageRoot().toString()));
        return new LocalFileStorage(root);
    }

    @Bean
    @ConditionalOnMissingBean
    public FileAccessPolicy fileAccessPolicy() {
        return FileAccessPolicy.ownerOnly();
    }

    @Bean
    @ConditionalOnMissingBean
    public StoredFileRepository storedFileRepository(
            JdbcTemplate jdbcTemplate,
            TraceContextView traceContext,
            ObjectProvider<AuditActorProvider> actorProvider,
            ObjectProvider<Clock> clock
    ) {
        return new JdbcStoredFileRepository(jdbcTemplate, traceContext,
                actorProvider.getIfAvailable(() -> java.util.OptionalLong::empty),
                clock.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    @ConditionalOnMissingBean
    public StoredFileService storedFileService(
            FilePolicyValidator validator,
            LocalFileStorage storage,
            StoredFileRepository repository,
            EnvelopeCryptoService cryptoService,
            FileAccessPolicy accessPolicy
    ) {
        return new StoredFileService(validator, storage, repository, cryptoService, accessPolicy);
    }
}
