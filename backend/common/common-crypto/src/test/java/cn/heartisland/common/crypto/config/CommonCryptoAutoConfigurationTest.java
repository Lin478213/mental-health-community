package cn.heartisland.common.crypto.config;

import cn.heartisland.common.crypto.envelope.EnvelopeCryptoService;
import cn.heartisland.common.crypto.key.MasterKeyProvider;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

class CommonCryptoAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(CommonCryptoAutoConfiguration.class));

    @Test
    void bindsConfiguredBase64KeysAndCurrentVersion() {
        String v1 = base64Key((byte) 1);
        String v2 = base64Key((byte) 2);

        contextRunner
                .withPropertyValues(
                        "heart-island.environment=prod",
                        "heart-island.crypto.current-key-version=v2",
                        "heart-island.crypto.keys.v1=" + v1,
                        "heart-island.crypto.keys.v2=" + v2)
                .run(context -> {
                    MasterKeyProvider provider = context.getBean(MasterKeyProvider.class);
                    assertThat(provider.current().version()).isEqualTo("v2");
                    assertThat(provider.byVersion("v1").toBase64()).isEqualTo(v1);
                    assertThat(context).hasSingleBean(EnvelopeCryptoService.class);
                });
    }

    @Test
    void rejectsMissingCurrentKeyVersion() {
        contextRunner
                .withPropertyValues(
                        "heart-island.environment=prod",
                        "heart-island.crypto.current-key-version=v2",
                        "heart-island.crypto.keys.v1=" + base64Key((byte) 1))
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseInstanceOf(IllegalStateException.class)
                        .rootCause()
                        .hasMessageContaining("current-key-version 'v2' not found"));
    }

    @Test
    void rejectsInvalidKeyLengthDuringBinding() {
        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);

        contextRunner
                .withPropertyValues(
                        "heart-island.environment=prod",
                        "heart-island.crypto.current-key-version=v1",
                        "heart-island.crypto.keys.v1=" + shortKey)
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseInstanceOf(IllegalArgumentException.class)
                        .rootCause()
                        .hasMessageContaining("master key must be exactly 32 bytes"));
    }

    @Test
    void rejectsEmptyKeysOutsideLocalOrTest() {
        contextRunner
                .withPropertyValues("heart-island.environment=prod")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseInstanceOf(IllegalStateException.class)
                        .rootCause()
                        .hasMessageContaining("heart-island.crypto.keys must be configured"));
    }

    @Test
    void allowsEmptyKeysForLocalAndTestProfile() {
        contextRunner
                .withPropertyValues("heart-island.environment=local")
                .run(context -> assertThat(context).hasSingleBean(EnvelopeCryptoService.class));

        contextRunner
                .withPropertyValues("heart-island.environment=prod")
                .withPropertyValues("spring.profiles.active=test")
                .run(context -> assertThat(context).hasSingleBean(EnvelopeCryptoService.class));
    }

    private static String base64Key(byte value) {
        byte[] key = new byte[32];
        java.util.Arrays.fill(key, value);
        return Base64.getEncoder().encodeToString(key);
    }
}
