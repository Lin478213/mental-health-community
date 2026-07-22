package cn.heartisland.common.security.token;

import cn.heartisland.common.security.AuthErrorCode;

/**
 * Raised when {@link ReauthTokenService#verify(String, long, String)} cannot accept a
 * presented reauthentication token. Maps to {@link AuthErrorCode#REAUTH_TOKEN_INVALID}
 * uniformly — the admin module renders that single code on the {@code X-Reauth-Token}
 * failure paths (plan §5.14).
 */
public class InvalidReauthTokenException extends RuntimeException {

    private final AuthErrorCode errorCode;

    public InvalidReauthTokenException(AuthErrorCode errorCode, String detail) {
        super(detail == null ? errorCode.message() : errorCode.message() + " (" + detail + ")");
        this.errorCode = errorCode;
    }

    public AuthErrorCode errorCode() {
        return errorCode;
    }
}