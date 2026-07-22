package cn.heartisland.common.crypto;

import cn.heartisland.common.core.error.ErrorCode;

/**
 * Stable crypto error codes owned by {@code common-crypto}. Format follows plan §5.14
 * {@code <PREFIX>-<HTTP>-<SEQUENCE>}; published codes are never re-used.
 *
 * <p>The {@code CRYPTO} prefix is reserved for encryption/decryption failures surfaced through
 * business modules; the business modules themselves translate their resource-not-found and
 * permission errors via {@link cn.heartisland.common.core.error.CommonErrorCode}.
 */
public enum CryptoErrorCode implements ErrorCode {
    DECRYPT_FAILED("CRYPTO-500-001", "密文解密失败"),
    ENCRYPT_FAILED("CRYPTO-500-002", "密文加密失败"),
    KEY_VERSION_NOT_FOUND("CRYPTO-500-003", "没有找到对应版本的主密钥"),
    INVALID_KEY_MATERIAL("CRYPTO-500-004", "主密钥材料无效");

    private final String code;
    private final String message;

    CryptoErrorCode(String code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
}