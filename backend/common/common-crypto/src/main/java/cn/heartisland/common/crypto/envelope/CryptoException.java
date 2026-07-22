package cn.heartisland.common.crypto.envelope;

import cn.heartisland.common.crypto.CryptoErrorCode;

/**
 * Raised by {@link EnvelopeCryptoService} when encryption or decryption fails (GCM auth tag
 * mismatch, tampered nonce/ciphertext, wrong master key, AAD mismatch, malformed envelope).
 * Maps to {@link CryptoErrorCode#DECRYPT_FAILED} or {@link CryptoErrorCode#ENCRYPT_FAILED}.
 */
public class CryptoException extends RuntimeException {

    private final CryptoErrorCode errorCode;

    public CryptoException(CryptoErrorCode errorCode, String detail) {
        super(detail == null ? errorCode.message() : errorCode.message() + " (" + detail + ")");
        this.errorCode = errorCode;
    }

    public CryptoException(CryptoErrorCode errorCode, String detail, Throwable cause) {
        super(detail == null ? errorCode.message() : errorCode.message() + " (" + detail + ")", cause);
        this.errorCode = errorCode;
    }

    public CryptoErrorCode errorCode() {
        return errorCode;
    }
}