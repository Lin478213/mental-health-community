package cn.heartisland.common.crypto.envelope;

/**
 * Result of {@link EnvelopeCryptoService#encrypt(byte[], Aad)}. Envelope layout per plan §6.8:
 *
 * <pre>
 * +-------------+----------------+--------------+------------------+---------------------------+
 * | algoVersion | masterKeyVer.  | dekWrapNonce | wrappedDataKey   | plaintextNonce | plaintext |
 * | (1 byte)    | (len+UTF8)     | (12 bytes)   | (variable)       | (12 bytes)      | +authtag  |
 * +-------------+----------------+--------------+------------------+---------------------------+
 * </pre>
 *
 * The record fields expose the parts individually for audit / inspection;
 * {@link EnvelopeCryptoService#packEnvelope} and {@link EnvelopeCryptoService#unpackEnvelope(byte[])}
 * round-trip them to a single byte[] column.
 *
 * @param ciphertext      data-key-encrypted payload (GCM auth tag is appended to this byte array
 *                        per JCA convention; clients treat it as opaque).
 * @param wrappedDataKey  master-key-wrapped per-record data key; decrypt before use.
 * @param dekWrapNonce    96-bit GCM nonce used for the master-key → data-key wrap pass.
 * @param plaintextNonce  96-bit GCM nonce used for the data-key → plaintext lock pass.
 *                        Distinct from dekWrapNonce per call; both are freshly random.
 * @param keyVersion      master key version that wrapped the data key; needed at decrypt time
 *                        to look the right master key up (rotation: old envelopes keep readable).
 * @param algorithmVersion envelope format version; lets us evolve the on-disk format without
 *                        ambiguous partial migrations.
 */
public record EncryptedEnvelope(
        byte[] ciphertext,
        byte[] wrappedDataKey,
        byte[] dekWrapNonce,
        byte[] plaintextNonce,
        String keyVersion,
        int algorithmVersion
) {

    public EncryptedEnvelope {
        if (ciphertext == null || ciphertext.length == 0) {
            throw new IllegalArgumentException("ciphertext must not be empty");
        }
        if (wrappedDataKey == null || wrappedDataKey.length == 0) {
            throw new IllegalArgumentException("wrappedDataKey must not be empty");
        }
        if (dekWrapNonce == null || dekWrapNonce.length != 12) {
            throw new IllegalArgumentException("dekWrapNonce must be exactly 12 bytes (GCM 96-bit IV)");
        }
        if (plaintextNonce == null || plaintextNonce.length != 12) {
            throw new IllegalArgumentException("plaintextNonce must be exactly 12 bytes (GCM 96-bit IV)");
        }
        if (keyVersion == null || keyVersion.isBlank()) {
            throw new IllegalArgumentException("keyVersion must not be blank");
        }
    }

    @Override public byte[] ciphertext() { return ciphertext.clone(); }
    @Override public byte[] wrappedDataKey() { return wrappedDataKey.clone(); }
    @Override public byte[] dekWrapNonce() { return dekWrapNonce.clone(); }
    @Override public byte[] plaintextNonce() { return plaintextNonce.clone(); }
}