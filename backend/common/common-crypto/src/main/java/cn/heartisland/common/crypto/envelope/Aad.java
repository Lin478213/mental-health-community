package cn.heartisland.common.crypto.envelope;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Additional Authenticated Data bound to an envelope so the same ciphertext cannot be lifted
 * across records or field roles (plan §6.8 "将资源类型、资源 ID 和字段用途绑定到密文").
 *
 * <p>Serialized deterministically before being passed to GCM as AAD. The byte layout is
 * length-prefixed so a consumer of the AAD cannot be tricked by swapping shorter prefixes —
 * a single AAD field 0x00 followed by "evil" cannot become the prefix of a legitimately
 * short AAD matched against a different record.
 *
 * <pre>
 * [int32 ResourceTypeLength][ResourceType bytes][int64 ResourceId][int32 FieldPurposeLen][FieldPurpose]
 * </pre>
 *
 * @param resourceType business tag, e.g. {@code "anonymous-post-identity"}, {@code "counselor-material"},
 *                     {@code "consultation-record"}. Single source of truth; module-defined.
 * @param resourceId   business id of the row whose ciphertext this envelope protects; {@code 0L}
 *                     when the field is per-row-unique already (e.g. an anonymous alias token).
 * @param fieldPurpose modulo of the field within that row, e.g. {@code "plaintext-link"},
 *                     {@code "consultation-message-body"}. Required so the SAME row cannot have
 *                     one field's ciphertext pasted into another field.
 */
public record Aad(String resourceType, long resourceId, String fieldPurpose) {

    public Aad {
        if (resourceType == null || resourceType.isBlank()) {
            throw new IllegalArgumentException("resourceType must not be blank");
        }
        if (fieldPurpose == null || fieldPurpose.isBlank()) {
            throw new IllegalArgumentException("fieldPurpose must not be blank");
        }
    }

    /** Serialize to stable bytes (length-prefixed) fed to GCM as AAD on encrypt/decrypt. */
    public byte[] toBytes() {
        byte[] type = resourceType.getBytes(StandardCharsets.UTF_8);
        byte[] purpose = fieldPurpose.getBytes(StandardCharsets.UTF_8);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(
                4 + type.length + 8 + 4 + purpose.length);
        writeInt(out, type.length);
        out.writeBytes(type);
        writeLong(out, resourceId);
        writeInt(out, purpose.length);
        out.writeBytes(purpose);
        return out.toByteArray();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Aad aad)) return false;
        return resourceId == aad.resourceId
                && Objects.equals(resourceType, aad.resourceType)
                && Objects.equals(fieldPurpose, aad.fieldPurpose);
    }

    @Override
    public int hashCode() {
        return Objects.hash(resourceType, resourceId, fieldPurpose);
    }

    private static void writeInt(java.io.ByteArrayOutputStream out, int v) {
        out.write((v >>> 24) & 0xFF);
        out.write((v >>> 16) & 0xFF);
        out.write((v >>> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    private static void writeLong(java.io.ByteArrayOutputStream out, long v) {
        out.write((int) (v >>> 56) & 0xFF);
        out.write((int) (v >>> 48) & 0xFF);
        out.write((int) (v >>> 40) & 0xFF);
        out.write((int) (v >>> 32) & 0xFF);
        out.write((int) (v >>> 24) & 0xFF);
        out.write((int) (v >>> 16) & 0xFF);
        out.write((int) (v >>> 8) & 0xFF);
        out.write((int) v & 0xFF);
    }
}