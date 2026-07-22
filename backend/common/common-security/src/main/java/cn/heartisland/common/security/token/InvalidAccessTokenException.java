package cn.heartisland.common.security.token;

import cn.heartisland.common.security.AuthErrorCode;

/**
 * Raised when {@link AccessTokenService#verify(String, long)} cannot accept a presented
 * token. Maps to either {@link AuthErrorCode#TOKEN_INVALID} (bad signature, expired,
 * malformed, wrong issuer/claims) or {@link AuthErrorCode#TOKEN_REVOKED} (token-version
 * mismatch → session was revoked by password change, admin reset, ban, or forced logout).
 *
 * <p>Carries the stable {@link AuthErrorCode} so the REST/STOMP boundary surfaces a single
 * consistent code instead of minting new {@code AUTH-401-*} variants per failure mode.
 */
public class InvalidAccessTokenException extends RuntimeException {

    private final AuthErrorCode errorCode;

    public InvalidAccessTokenException(AuthErrorCode errorCode, String detail) {
        super(detail == null ? errorCode.message() : errorCode.message() + " (" + detail + ")");
        this.errorCode = errorCode;
    }

    public AuthErrorCode errorCode() {
        return errorCode;
    }
}