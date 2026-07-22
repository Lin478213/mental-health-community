package cn.heartisland.common.crypto.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Configuration for {@code common-crypto}. Mirrors plan §6.8: master keys are supplied via
 * environment variables or Docker Secret; the current version is what new encryptions are
 * signed with, prior versions are read-only for decryption during rotation.
 *
 * <p>Properties live under the {@code heart-island.crypto} prefix. The simplest production
 * wiring is:
 * <pre>
 * heart-island.crypto:
 *   current-key-version: v2
 *   keys:
 *     v1: ${HEART_ISLAND_MASTER_KEY_V1}
 *     v2: ${HEART_ISLAND_MASTER_KEY_V2}
 * </pre>
 *
 * <p>For local dev a single self-generated key is acceptable; the auto-configuration fills
 * one in only when no keys are supplied so unit tests can boot without env vars. Production
 * deployments MUST supply keys explicitly — the auto-configuration logs a loud WARN when
 * the default key is in use.
 */
@Validated
@ConfigurationProperties(prefix = "heart-island.crypto")
public class CommonCryptoProperties {

    /**
     * Version label of the key used for new encryptions. Must be present in {@link #keys}.
     */
    @NotBlank
    private String currentKeyVersion = "v1";

    /**
     * Map of version label → base64-encoded 256-bit master key. Linked hash map preserves
     * declaration order in logs so a dump of the keys map keeps the operator's mental order.
     */
    private final Map<String, String> keys = new LinkedHashMap<>();

    public String getCurrentKeyVersion() { return currentKeyVersion; }
    public void setCurrentKeyVersion(String currentKeyVersion) { this.currentKeyVersion = currentKeyVersion; }
    public Map<String, String> getKeys() { return keys; }
}