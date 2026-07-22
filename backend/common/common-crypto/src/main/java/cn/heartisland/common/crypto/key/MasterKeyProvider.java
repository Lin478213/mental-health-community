package cn.heartisland.common.crypto.key;

import cn.heartisland.common.crypto.CryptoErrorCode;
import cn.heartisland.common.crypto.config.CommonCryptoProperties;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Provides versioned master keys to {@link cn.heartisland.common.crypto.envelope.EnvelopeCryptoService}.
 *
 * <p>The default implementation reads keys from {@link CommonCryptoProperties#getKeys()}
 * (base64-encoded 256-bit AES key material keyed by version label); business modules that
 * want to source keys from a Vault / KMS / Docker Secret can supply their own bean (the
 * auto-configuration registers ours with {@code @ConditionalOnMissingBean} so user-supplied
 * beans win).
 *
 * <p>Two key methods cover plan §6.8's "支持读取旧版本和使用当前版本写入": {@link #current()}
 * returns the live write key, {@link #byVersion(String)} is used during decryption to find
 * the historical key that wrapped a particular envelope.
 */
public interface MasterKeyProvider {

    /** Current master key used to wrap new data keys. */
    MasterKey current();

    /**
     * Look up a master key by version label. Throws {@link CryptoKeyException} (mapping to
     * {@link CryptoErrorCode#KEY_VERSION_NOT_FOUND}) when the version is no longer available,
     * e.g. a ciphertext encrypted under {@code v1} whose entry was pruned after a completed
     * rotation.
     */
    MasterKey byVersion(String version);

    /**
     * Default implementation. Reading the properties map and constructing {@link MasterKey}
     * objects is relatively cheap but involves base64 decode + array copy, so the cache is
     * populated once at construction rather than on every decrypt call.
     */
    class Default implements MasterKeyProvider {

        private final Map<String, MasterKey> keys;
        private final String currentVersion;

        public Default(CommonCryptoProperties props) {
            Objects.requireNonNull(props, "props must not be null");
            this.currentVersion = props.getCurrentKeyVersion();
            if (props.getKeys().isEmpty()) {
                // Local-dev fallback: generate a single in-memory key so unit tests can
                // boot without env vars. Logged by the auto-configuration.
                this.keys = Map.of(currentVersion, generateDevKey(currentVersion));
            } else {
                Map<String, MasterKey> built = new LinkedHashMap<>();
                for (var entry : props.getKeys().entrySet()) {
                    built.put(entry.getKey(), MasterKey.fromBase64(entry.getKey(), entry.getValue()));
                }
                this.keys = Map.copyOf(built);
            }
            if (!keys.containsKey(currentVersion)) {
                throw new IllegalStateException(
                        "current-key-version '" + currentVersion + "' not found in keys map");
            }
        }

        @Override
        public MasterKey current() {
            return keys.get(currentVersion);
        }

        @Override
        public MasterKey byVersion(String version) {
            MasterKey key = keys.get(version);
            if (key == null) {
                throw new CryptoKeyException(CryptoErrorCode.KEY_VERSION_NOT_FOUND, version);
            }
            return key;
        }

        private static MasterKey generateDevKey(String version) {
            SecureRandom random = new SecureRandom();
            byte[] raw = new byte[32];
            random.nextBytes(raw);
            try {
                // Encode then re-decode through MasterKey.fromBase64 to exercise the same
                // construction path as production properties-backed wiring.
                String base64 = Base64.getEncoder().encodeToString(raw);
                return MasterKey.fromBase64(version, base64);
            } finally {
                java.util.Arrays.fill(raw, (byte) 0);
            }
        }
    }
}