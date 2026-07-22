package cn.heartisland.common.crypto;

import cn.heartisland.common.crypto.config.CommonCryptoProperties;
import cn.heartisland.common.crypto.envelope.Aad;
import cn.heartisland.common.crypto.envelope.CryptoException;
import cn.heartisland.common.crypto.envelope.EncryptedEnvelope;
import cn.heartisland.common.crypto.envelope.EnvelopeCryptoService;
import cn.heartisland.common.crypto.key.MasterKey;
import cn.heartisland.common.crypto.key.MasterKeyProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pure unit tests for {@link EnvelopeCryptoService} using a fixed in-process provider. No
 * Spring context — the service is a plain POJO. Covers plan §6.8 acceptance:
 * 篡改、错密钥、AAD、轮换、Nonce 唯一、信封往返。
 */
class EnvelopeCryptoServiceTest {

    private static final byte[] PLAINTEXT = "匿名身份明文-需要保护".getBytes(StandardCharsets.UTF_8);
    private static final Aad AAD = new Aad("anonymous-post-identity", 42L, "user-id-binding");

    private MasterKeyProvider provider;
    private EnvelopeCryptoService service;

    @BeforeEach
    void setUp() {
        CommonCryptoProperties props = new CommonCryptoProperties();
        SecureRandom random = new SecureRandom();
        byte[] k1 = new byte[32], k2 = new byte[32];
        random.nextBytes(k1);
        random.nextBytes(k2);
        props.getKeys().put("v1", java.util.Base64.getEncoder().encodeToString(k1));
        props.getKeys().put("v2", java.util.Base64.getEncoder().encodeToString(k2));
        props.setCurrentKeyVersion("v2");
        provider = new MasterKeyProvider.Default(props);
        service = new EnvelopeCryptoService(provider);
    }

    @Test
    void encryptDecryptRoundTripReturnsOriginalPlaintext() {
        EncryptedEnvelope env = service.encrypt(PLAINTEXT, AAD);
        byte[] decrypted = service.decrypt(env, AAD);
        assertThat(decrypted).isEqualTo(PLAINTEXT);
    }

    @Test
    void packedRoundTripReturnsOriginalPlaintext() {
        EncryptedEnvelope env = service.encrypt(PLAINTEXT, AAD);
        byte[] packed = service.packEnvelope(env);
        byte[] decrypted = service.decryptPacked(packed, AAD);
        assertThat(decrypted).isEqualTo(PLAINTEXT);
    }

    @Test
    void decryptWithWrongAadFailsWithAuthTagMismatch() {
        EncryptedEnvelope env = service.encrypt(PLAINTEXT, AAD);
        Aad wrong = new Aad("anonymous-post-identity", 999L, "user-id-binding");
        assertThatThrownBy(() -> service.decrypt(env, wrong))
                .isInstanceOf(CryptoException.class)
                .extracting("errorCode")
                .isEqualTo(CryptoErrorCode.DECRYPT_FAILED);
    }

    @Test
    void decryptWithWrongFieldPurposeFails() {
        EncryptedEnvelope env = service.encrypt(PLAINTEXT, AAD);
        Aad wrong = new Aad("anonymous-post-identity", 42L, "wrong-purpose");
        assertThatThrownBy(() -> service.decrypt(env, wrong))
                .isInstanceOf(CryptoException.class)
                .extracting("errorCode")
                .isEqualTo(CryptoErrorCode.DECRYPT_FAILED);
    }

    @Test
    void decryptWithWrongResourceTypeFails() {
        EncryptedEnvelope env = service.encrypt(PLAINTEXT, AAD);
        Aad wrong = new Aad("wrong-type", 42L, "user-id-binding");
        assertThatThrownBy(() -> service.decrypt(env, wrong))
                .isInstanceOf(CryptoException.class)
                .extracting("errorCode")
                .isEqualTo(CryptoErrorCode.DECRYPT_FAILED);
    }

    @Test
    void tamperedCiphertextFailsWithAuthTagMismatch() {
        EncryptedEnvelope env = service.encrypt(PLAINTEXT, AAD);
        byte[] tampered = env.ciphertext().clone();
        tampered[0] ^= 0x01;
        EncryptedEnvelope bad = new EncryptedEnvelope(
                tampered, env.wrappedDataKey(), env.dekWrapNonce(), env.plaintextNonce(),
                env.keyVersion(), env.algorithmVersion());
        assertThatThrownBy(() -> service.decrypt(bad, AAD))
                .isInstanceOf(CryptoException.class)
                .extracting("errorCode")
                .isEqualTo(CryptoErrorCode.DECRYPT_FAILED);
    }

    @Test
    void tamperedDekWrapNonceFails() {
        EncryptedEnvelope env = service.encrypt(PLAINTEXT, AAD);
        byte[] badNonce = env.dekWrapNonce().clone();
        badNonce[0] ^= 0xFF;
        EncryptedEnvelope bad = new EncryptedEnvelope(
                env.ciphertext(), env.wrappedDataKey(), badNonce, env.plaintextNonce(),
                env.keyVersion(), env.algorithmVersion());
        assertThatThrownBy(() -> service.decrypt(bad, AAD))
                .isInstanceOf(CryptoException.class)
                .extracting("errorCode")
                .isEqualTo(CryptoErrorCode.DECRYPT_FAILED);
    }

    @Test
    void decryptWithUnknownKeyVersionFailsWithKeyVersionNotFound() {
        EncryptedEnvelope env = service.encrypt(PLAINTEXT, AAD);
        EncryptedEnvelope badVersion = new EncryptedEnvelope(
                env.ciphertext(), env.wrappedDataKey(), env.dekWrapNonce(), env.plaintextNonce(),
                "v999", env.algorithmVersion());
        assertThatThrownBy(() -> service.decrypt(badVersion, AAD))
                .isInstanceOf(cn.heartisland.common.crypto.key.CryptoKeyException.class)
                .extracting("errorCode")
                .isEqualTo(CryptoErrorCode.KEY_VERSION_NOT_FOUND);
    }

    @Test
    void encryptedUnderOldVersionStillDecryptableWhenCurrentIsNewer() {
        // Build a provider where v1 was current at encrypt time, then rotate to v2 still readable.
        CommonCryptoProperties props = new CommonCryptoProperties();
        SecureRandom random = new SecureRandom();
        byte[] k1 = new byte[32], k2 = new byte[32];
        random.nextBytes(k1);
        random.nextBytes(k2);
        props.getKeys().put("v1", java.util.Base64.getEncoder().encodeToString(k1));
        props.getKeys().put("v2", java.util.Base64.getEncoder().encodeToString(k2));

        props.setCurrentKeyVersion("v1");
        EnvelopeCryptoService underV1 = new EnvelopeCryptoService(new MasterKeyProvider.Default(props));
        EncryptedEnvelope envV1 = underV1.encrypt(PLAINTEXT, AAD);
        assertThat(envV1.keyVersion()).isEqualTo("v1");

        props.setCurrentKeyVersion("v2");
        EnvelopeCryptoService underV2 = new EnvelopeCryptoService(new MasterKeyProvider.Default(props));
        byte[] decrypted = underV2.decrypt(envV1, AAD);
        assertThat(decrypted).isEqualTo(PLAINTEXT);
    }

    @Test
    void newEncryptionUsesCurrentKeyVersion() {
        EncryptedEnvelope env = service.encrypt(PLAINTEXT, AAD);
        assertThat(env.keyVersion()).isEqualTo("v2");
    }

    @Test
    void samePlaintextProducesDifferentCiphertextAndNonces() {
        EncryptedEnvelope a = service.encrypt(PLAINTEXT, AAD);
        EncryptedEnvelope b = service.encrypt(PLAINTEXT, AAD);
        assertThat(a.ciphertext()).isNotEqualTo(b.ciphertext());
        assertThat(a.dekWrapNonce()).isNotEqualTo(b.dekWrapNonce());
        assertThat(a.plaintextNonce()).isNotEqualTo(b.plaintextNonce());
        assertThat(a.wrappedDataKey()).isNotEqualTo(b.wrappedDataKey());
    }

    @Test
    void manyEncryptionsProduceUniqueNoncesUnderSameKey() {
        java.util.Set<String> nonces = new java.util.HashSet<>();
        for (int i = 0; i < 200; i++) {
            EncryptedEnvelope env = service.encrypt(PLAINTEXT, AAD);
            nonces.add(java.util.HexFormat.of().formatHex(env.plaintextNonce()));
            nonces.add(java.util.HexFormat.of().formatHex(env.dekWrapNonce()));
        }
        assertThat(nonces).hasSize(400);
    }

    @Test
    void decryptFailsWhenPackedDataIsTruncated() {
        EncryptedEnvelope env = service.encrypt(PLAINTEXT, AAD);
        byte[] packed = service.packEnvelope(env);
        byte[] truncated = java.util.Arrays.copyOf(packed, packed.length / 2);
        assertThatThrownBy(() -> service.decryptPacked(truncated, AAD))
                .isInstanceOf(CryptoException.class)
                .extracting("errorCode")
                .isEqualTo(CryptoErrorCode.DECRYPT_FAILED);
    }

    @Test
    void decryptFailsWhenPackedDataIsCorrupted() {
        EncryptedEnvelope env = service.encrypt(PLAINTEXT, AAD);
        byte[] packed = service.packEnvelope(env);
        packed[packed.length - 1] ^= 0x80;
        assertThatThrownBy(() -> service.decryptPacked(packed, AAD))
                .isInstanceOf(CryptoException.class)
                .extracting("errorCode")
                .isEqualTo(CryptoErrorCode.DECRYPT_FAILED);
    }

    @Test
    void unpackRejectsUnknownAlgorithmVersion() {
        EncryptedEnvelope env = service.encrypt(PLAINTEXT, AAD);
        byte[] packed = service.packEnvelope(env);
        packed[0] = (byte) (EnvelopeCryptoService.CURRENT_ALGO_VERSION + 1);
        assertThatThrownBy(() -> service.unpackEnvelope(packed))
                .isInstanceOf(CryptoException.class)
                .extracting("errorCode")
                .isEqualTo(CryptoErrorCode.DECRYPT_FAILED);
    }

    @Test
    void encryptRejectsEmptyPlaintext() {
        assertThatThrownBy(() -> service.encrypt(new byte[0], AAD))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.encrypt(null, AAD))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void encryptRejectsNullAad() {
        assertThatThrownBy(() -> service.encrypt(PLAINTEXT, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void masterKeyRejectsWrongSizeBytes() {
        assertThatThrownBy(() -> new MasterKey("v1", new byte[16]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MasterKey("v1", new byte[64]))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void masterKeyRejectsBlankVersion() {
        assertThatThrownBy(() -> new MasterKey("", new byte[32]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MasterKey(null, new byte[32]))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
