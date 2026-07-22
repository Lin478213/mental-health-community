package cn.heartisland.common.crypto.key;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;

/**
 * A versioned master key used by {@link cn.heartisland.common.crypto.envelope.EnvelopeCryptoService}
 * to wrap/unwraps per-record data keys (plan §6.8 "信封加密：随机数据密钥加密正文，主密钥只包裹数据密钥").
 *
 * <p>The wrapped form stored alongside the ciphertext is the raw 32-byte key, never an
 * algorithm-prefixed JCE serialisation; {@link #toBytes()} and {@link #fromBytes(String, byte[])}
 * are the only conversions used.
 *
 * @param version  stable version label (e.g. {@code "v2"}); written into the envelope so old
 *                 ciphertexts can be re-wrapped under a new version during rotation.
 * @param keyBytes raw 32-byte AES-256 key material; defensively copied on construction.
 */
public record MasterKey(String version, byte[] keyBytes) {

    public MasterKey {
        if (version == null || version.isBlank()) {
            throw new IllegalArgumentException("version must not be blank");
        }
        Objects.requireNonNull(keyBytes, "keyBytes must not be null");
        if (keyBytes.length != 32) {
            throw new IllegalArgumentException("master key must be exactly 32 bytes (AES-256), got " + keyBytes.length);
        }
        keyBytes = keyBytes.clone();
    }

    /**
     * Build a JCE {@link SecretKey} bound to the AES algorithm. The returned key does not
     * retain a reference to this record's byte array; mutating the record's {@link #keyBytes()}
     * after building the {@link SecretKey} does not affect already-built keys.
     */
    public SecretKey toAesKey() {
        return new SecretKeySpec(keyBytes.clone(), "AES");
    }

    /** Raw key bytes for wrapping (always a fresh copy so callers cannot mutate the source). */
    @Override
    public byte[] keyBytes() {
        return keyBytes.clone();
    }

    /** Convenience encoder for log/dump purposes — base64 of the raw bytes. */
    public String toBase64() {
        return Base64.getEncoder().encodeToString(keyBytes);
    }

    /** Parse a key from raw 32-byte material together with a version label. */
    public static MasterKey fromBytes(String version, byte[] raw) {
        return new MasterKey(version, raw);
    }

    /** Parse a key from base64-encoded material together with a version label. */
    public static MasterKey fromBase64(String version, String base64) {
        if (version == null || version.isBlank()) {
            throw new IllegalArgumentException("version must not be blank");
        }
        if (base64 == null || base64.isBlank()) {
            throw new IllegalArgumentException("base64 must not be blank");
        }
        byte[] decoded = Base64.getDecoder().decode(base64);
        try {
            return new MasterKey(version, decoded);
        } finally {
            Arrays.fill(decoded, (byte) 0);
        }
    }
}