package cn.heartisland.common.crypto.envelope;

import cn.heartisland.common.crypto.CryptoErrorCode;
import cn.heartisland.common.crypto.key.CryptoKeyException;
import cn.heartisland.common.crypto.key.MasterKey;
import cn.heartisland.common.crypto.key.MasterKeyProvider;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Objects;

/**
 * Field-level AES-256-GCM envelope encryption. Per plan §6.8:
 *
 * <ul>
 *   <li>Each encrypt call generates two fresh 96-bit nonces via {@link SecureRandom} — one for
 *       the master-key → data-key wrap pass and one for the data-key → plaintext lock pass.
 *       Nonce re-use under the same key is forbidden (NIST SP 800-38D uniqueness requirement).</li>
 *   <li>Every plaintext is encrypted with a random one-shot data key (DEK); the master key only
 *       wraps the DEK. This isolates per-record entropy and limits master-key exposure to the
 *       small DEK length rather than the full field payload.</li>
 *   <li>The envelope carries algoVersion + masterKeyVersion + dekWrapNonce + wrappedDek +
 *       plaintextNonce + ciphertext+authtag so callers persist a single self-contained payload.</li>
 *   <li>{@link Aad} (resource type / resource id / field purpose) is fed as GCM AAD on
 *       <em>both</em> DEK-wrap and plaintext-encryption passes, preventing cross-record and
 *       cross-field ciphertext swaps.</li>
 *   <li>Decryption looks up the master key by the stored version (rotation: old envelopes stay
 *       readable; new encryptions use the current version); GCM auth verifies before any
 *       plaintext is returned.</li>
 * </ul>
 *
 * <p>The service does not log plaintext, data keys, or master keys; only {@link CryptoErrorCode}
 * codes and short non-sensitive failure detail reach the audit trail.
 */
public class EnvelopeCryptoService {

    /** GCM auth tag length in bits. */
    private static final int GCM_TAG_BITS = 128;
    private static final int GCM_NONCE_BYTES = 12;
    private static final int DEK_BYTES = 32;

    /** Current envelope layout version; bump when the on-disk format changes. */
    public static final int CURRENT_ALGO_VERSION = 1;

    private final MasterKeyProvider keyProvider;
    private final SecureRandom random;

    public EnvelopeCryptoService(MasterKeyProvider keyProvider) {
        this(keyProvider, new SecureRandom());
    }

    /** Visible for tests so deterministic randomness can be injected. */
    EnvelopeCryptoService(MasterKeyProvider keyProvider, SecureRandom random) {
        this.keyProvider = Objects.requireNonNull(keyProvider, "keyProvider must not be null");
        this.random = Objects.requireNonNull(random, "random must not be null");
    }

    /**
     * Encrypt {@code plaintext} under a fresh per-record DEK which is then wrapped by the
     * current master key. The returned envelope is self-contained and can be persisted
     * as a single column via {@link #packEnvelope(EncryptedEnvelope)}.
     */
    public EncryptedEnvelope encrypt(byte[] plaintext, Aad aad) {
        if (plaintext == null || plaintext.length == 0) {
            throw new IllegalArgumentException("plaintext must not be empty");
        }
        Objects.requireNonNull(aad, "aad must not be null");

        byte[] dataKey = new byte[DEK_BYTES];
        try {
            random.nextBytes(dataKey);
            SecretKeySpec dek = new SecretKeySpec(dataKey, "AES");
            MasterKey masterKey = keyProvider.current();
            byte[] masterNonce = newNonce();
            byte[] wrappedDek = aesGcmEncrypt(masterKey.toAesKey(), masterNonce, dataKey, aad.toBytes());

            byte[] plaintextNonce = newNonce();
            byte[] ciphertext = aesGcmEncrypt(dek, plaintextNonce, plaintext, aad.toBytes());

            return new EncryptedEnvelope(ciphertext, wrappedDek, masterNonce, plaintextNonce,
                    masterKey.version(), CURRENT_ALGO_VERSION);
        } catch (CryptoException e) {
            throw e;
        } catch (Exception e) {
            throw new CryptoException(CryptoErrorCode.ENCRYPT_FAILED, "aes-gcm", e);
        } finally {
            Arrays.fill(dataKey, (byte) 0);
        }
    }

    /**
     * Decrypt an envelope produced by {@link #encrypt(byte[], Aad)}. The looked-up master key
     * version is taken from the envelope, allowing rotation (old envelopes readable via
     * historical key versions). AAD must be supplied by the caller and must equal the AAD
     * used at encrypt time bit-for-bit, otherwise GCM auth tag verification fails.
     */
    public byte[] decrypt(EncryptedEnvelope envelope, Aad aad) {
        Objects.requireNonNull(envelope, "envelope must not be null");
        Objects.requireNonNull(aad, "aad must not be null");
        byte[] dataKey = new byte[DEK_BYTES];
        try {
            MasterKey masterKey = keyProvider.byVersion(envelope.keyVersion());
            byte[] unwrapped = aesGcmDecrypt(masterKey.toAesKey(),
                    envelope.dekWrapNonce(), envelope.wrappedDataKey(), aad.toBytes());
            if (unwrapped.length != DEK_BYTES) {
                throw new CryptoException(CryptoErrorCode.DECRYPT_FAILED, "dek-size=" + unwrapped.length);
            }
            System.arraycopy(unwrapped, 0, dataKey, 0, DEK_BYTES);
            SecretKeySpec dek = new SecretKeySpec(dataKey, "AES");
            return aesGcmDecrypt(dek, envelope.plaintextNonce(), envelope.ciphertext(), aad.toBytes());
        } catch (CryptoException | CryptoKeyException e) {
            // Preserve the original error code: DECRYPT_FAILED for cipher failures, or
            // KEY_VERSION_NOT_FOUND when the envelope's master key version was pruned after
            // a completed rotation. Letting the generic catch below swallow CryptoKeyException
            // would recategorise a missing-key-version as a generic decrypt failure and hide
            // the operationally distinct root cause from the audit log.
            throw e;
        } catch (Exception e) {
            throw new CryptoException(CryptoErrorCode.DECRYPT_FAILED, "aes-gcm", e);
        } finally {
            Arrays.fill(dataKey, (byte) 0);
        }
    }

    /**
     * Pack an envelope into a self-contained byte array suitable for a single DB column.
     * Layout: algoVer(1) | keyVerLen(2) | keyVer(UTF8) | dekWrapNonce(12) | plaintextNonce(12) |
     * dekLen(4) | wrappedDek | ciphertext. Network byte order for length fields.
     */
    public byte[] packEnvelope(EncryptedEnvelope env) {
        Objects.requireNonNull(env, "envelope must not be null");
        byte[] keyVer = env.keyVersion().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] dekWrapNonce = env.dekWrapNonce();
        byte[] plaintextNonce = env.plaintextNonce();
        byte[] wrappedDek = env.wrappedDataKey();
        byte[] ciphertext = env.ciphertext();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(
                1 + 2 + keyVer.length + 12 + 12 + 4 + wrappedDek.length + ciphertext.length);
        out.write((byte) env.algorithmVersion());
        writeShort(out, keyVer.length);
        out.writeBytes(keyVer);
        out.writeBytes(dekWrapNonce);
        out.writeBytes(plaintextNonce);
        writeInt(out, wrappedDek.length);
        out.writeBytes(wrappedDek);
        out.writeBytes(ciphertext);
        return out.toByteArray();
    }

    /**
     * Parse a byte array produced by {@link #packEnvelope(EncryptedEnvelope)} back into an
     * {@link EncryptedEnvelope}. Length fields use network byte order; throws a
     * {@link CryptoException} with {@link CryptoErrorCode#DECRYPT_FAILED} when the layout is
     * malformed so business modules never see raw {@code IndexOutOfBoundsException}.
     */
    public EncryptedEnvelope unpackEnvelope(byte[] packed) {
        Objects.requireNonNull(packed, "packed must not be null");
        try {
            java.io.ByteArrayInputStream in = new java.io.ByteArrayInputStream(packed);
            int algoVersion = in.read();
            if (algoVersion < 0) throw malformedPackedEnvelope("algoVersion");
            if (algoVersion != CURRENT_ALGO_VERSION) {
                throw malformedPackedEnvelope("unsupported algoVersion=" + algoVersion);
            }
            int keyVerLen = readShort(in);
            if (keyVerLen <= 0 || keyVerLen > 1024) {
                throw malformedPackedEnvelope("keyVerLen=" + keyVerLen);
            }
            byte[] keyVer = new byte[keyVerLen];
            readFully(in, keyVer, "keyVer");
            byte[] dekWrapNonce = new byte[GCM_NONCE_BYTES];
            readFully(in, dekWrapNonce, "dekWrapNonce");
            byte[] plaintextNonce = new byte[GCM_NONCE_BYTES];
            readFully(in, plaintextNonce, "plaintextNonce");
            int wrappedDekLen = readInt(in);
            if (wrappedDekLen <= 0 || wrappedDekLen > 100_000) {
                throw malformedPackedEnvelope("wrappedDekLen=" + wrappedDekLen);
            }
            byte[] wrappedDek = new byte[wrappedDekLen];
            readFully(in, wrappedDek, "wrappedDek");
            int remaining = in.available();
            if (remaining <= 0) throw malformedPackedEnvelope("ciphertext-missing");
            byte[] ciphertext = new byte[remaining];
            readFully(in, ciphertext, "ciphertext");
            return new EncryptedEnvelope(ciphertext, wrappedDek, dekWrapNonce, plaintextNonce,
                    new String(keyVer, java.nio.charset.StandardCharsets.UTF_8), algoVersion);
        } catch (CryptoException e) {
            throw e;
        } catch (Exception e) {
            throw new CryptoException(CryptoErrorCode.DECRYPT_FAILED, "unpack", e);
        }
    }

    /**
     * Decrypt a packed envelope in a single call (convenience for callers that persist one
     * BLOB column rather than split columns). Same AAD contract as {@link #decrypt}.
     */
    public byte[] decryptPacked(byte[] packed, Aad aad) {
        return decrypt(unpackEnvelope(packed), aad);
    }

    // --- internal helpers ---------------------------------------------------

    private byte[] newNonce() {
        byte[] nonce = new byte[GCM_NONCE_BYTES];
        random.nextBytes(nonce);
        return nonce;
    }

    private static byte[] aesGcmEncrypt(javax.crypto.SecretKey key, byte[] nonce, byte[] plaintext, byte[] aad)
            throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, nonce));
        cipher.updateAAD(aad);
        return cipher.doFinal(plaintext);
    }

    private static byte[] aesGcmDecrypt(javax.crypto.SecretKey key, byte[] nonce, byte[] ciphertext, byte[] aad)
            throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, nonce));
        cipher.updateAAD(aad);
        return cipher.doFinal(ciphertext);
    }

    private static CryptoException malformedPackedEnvelope(String detail) {
        return new CryptoException(CryptoErrorCode.DECRYPT_FAILED, "malformed envelope: " + detail);
    }

    private static void writeShort(java.io.ByteArrayOutputStream out, int v) {
        out.write((v >>> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    private static void writeInt(java.io.ByteArrayOutputStream out, int v) {
        out.write((v >>> 24) & 0xFF);
        out.write((v >>> 16) & 0xFF);
        out.write((v >>> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    private static int readShort(java.io.ByteArrayInputStream in) {
        int hi = in.read();
        int lo = in.read();
        if (hi < 0 || lo < 0) throw malformedPackedEnvelope("readShort EOF");
        return (hi << 8) | lo;
    }

    private static int readInt(java.io.ByteArrayInputStream in) {
        int b1 = in.read(), b2 = in.read(), b3 = in.read(), b4 = in.read();
        if (b1 < 0 || b2 < 0 || b3 < 0 || b4 < 0) throw malformedPackedEnvelope("readInt EOF");
        return (b1 << 24) | (b2 << 16) | (b3 << 8) | b4;
    }

    private static void readFully(java.io.ByteArrayInputStream in, byte[] buf, String name) {
        int off = 0, need = buf.length;
        while (off < need) {
            int read = in.read(buf, off, need - off);
            if (read < 0) throw malformedPackedEnvelope("read " + name + " EOF at " + off);
            off += read;
        }
    }
}
