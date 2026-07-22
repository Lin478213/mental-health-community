package cn.heartisland.common.crypto.config;

import cn.heartisland.common.crypto.envelope.EnvelopeCryptoService;
import cn.heartisland.common.crypto.key.MasterKeyProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

import java.util.Arrays;

/**
 * Auto-configuration surfaced through
 * {@code META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports}.
 *
 * <p>Wires:
 * <ul>
 *   <li>{@link MasterKeyProvider} — default reads keys from {@link CommonCryptoProperties}; if
 *       the properties map is empty a single in-memory dev key is generated only for
 *       local/test execution under the configured {@code current-key-version}. Business modules
 *       that source keys from a Vault/KMS/Docker Secret can supply their own bean and override
 *       via {@code @ConditionalOnMissingBean}.</li>
 *   <li>{@link EnvelopeCryptoService} — the AES-256-GCM envelope encryption façade; business
 *       modules inject this bean, never the raw {@link MasterKeyProvider}.</li>
 * </ul>
 *
 * <p>{@code @ConditionalOnClass(EnvelopeCryptoService.class)} guards the auto-configuration so
 * business modules that want to stay crypto-free (none currently exist, but the contract is
 * symmetric with common-redis/common-security) can omit the module entirely.
 */
@AutoConfiguration
@ConditionalOnClass(EnvelopeCryptoService.class)
@EnableConfigurationProperties(CommonCryptoProperties.class)
public class CommonCryptoAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(CommonCryptoAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean(MasterKeyProvider.class)
    public MasterKeyProvider masterKeyProvider(CommonCryptoProperties props, Environment environment) {
        if (props.getKeys().isEmpty()) {
            String appEnvironment = environment.getProperty("heart-island.environment", "local");
            boolean testProfile = Arrays.asList(environment.getActiveProfiles()).contains("test");
            if (!testProfile && !"local".equalsIgnoreCase(appEnvironment)) {
                throw new IllegalStateException("heart-island.crypto.keys must be configured outside local/test");
            }
            log.warn("heart-island.crypto.keys is empty; using an in-memory random master key. "
                    + "This MUST be overridden with an env/Secret key in any non-test deployment.");
        }
        return new MasterKeyProvider.Default(props);
    }

    @Bean
    @ConditionalOnMissingBean(EnvelopeCryptoService.class)
    public EnvelopeCryptoService envelopeCryptoService(MasterKeyProvider keyProvider) {
        return new EnvelopeCryptoService(keyProvider);
    }
}
