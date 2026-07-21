package cn.heartisland.app.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class HeartIslandPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(PropertiesConfiguration.class));

    @Test
    void bindsAndNormalizesValidConfiguration() {
        contextRunner
                .withPropertyValues(
                        "heart-island.environment=test",
                        "heart-island.storage-root=./target/test-storage",
                        "heart-island.allowed-origins[0]=http://localhost:5173"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    HeartIslandProperties properties = context.getBean(HeartIslandProperties.class);
                    assertThat(properties.storageRoot()).isAbsolute().isNormalized();
                    assertThat(properties.allowedOrigins()).containsExactly("http://localhost:5173");
                });
    }

    @Test
    void rejectsMissingAllowedOrigins() {
        contextRunner
                .withPropertyValues(
                        "heart-island.environment=test",
                        "heart-island.storage-root=./target/test-storage"
                )
                .run(context -> assertThat(context).hasFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(HeartIslandProperties.class)
    static class PropertiesConfiguration {
    }
}
