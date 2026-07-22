package cn.heartisland.common.crypto.key;

import cn.heartisland.common.crypto.CryptoErrorCode;

/**
 * Raised when {@link MasterKeyProvider#byVersion(String)} cannot resolve a version label
 * (rotation pruned the old key, or the configuration is inconsistent). Maps to
 * {@link CryptoErrorCode#KEY_VERSION_NOT_FOUND}.
 */
public class CryptoKeyException extends RuntimeException {

    private final CryptoErrorCode errorCode;

    public CryptoKeyException(CryptoErrorCode errorCode, String detail) {
        super(detail == null ? errorCode.message() : errorCode.message() + " (" + detail + ")");
        this.errorCode = errorCode;
    }

    public CryptoErrorCode errorCode() {
        return errorCode;
    }
}