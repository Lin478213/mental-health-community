package cn.heartisland.common.security;

import cn.heartisland.common.core.error.ErrorCode;

/**
 * Stable auth/user error codes owned by {@code common-security}. Formats follow the
 * {@code <PREFIX>-<HTTP>-<SEQUENCE>} contract in plan §5.14; published codes are never
 * re-used or re-purposed.
 */
public enum AuthErrorCode implements ErrorCode {
    UNAUTHENTICATED("AUTH-401-001", "请先登录"),
    TOKEN_INVALID("AUTH-401-002", "登录令牌无效或已过期"),
    TOKEN_REVOKED("AUTH-401-003", "登录会话已撤销，请重新登录"),
    REFRESH_TOKEN_REUSE("AUTH-401-004", "刷新令牌被重复使用，会话已撤销"),
    MUST_CHANGE_PASSWORD("AUTH-403-001", "请先修改临时密码"),
    ACCESS_DENIED("AUTH-403-002", "你没有执行此操作的权限"),
    REAUTH_REQUIRED("AUTH-403-003", "该操作需要二次认证"),
    REAUTH_TOKEN_INVALID("AUTH-403-004", "二次认证凭证无效、过期或与当前操作不匹配"),
    ACCOUNT_DISABLED("AUTH-403-005", "账号已被禁用"),
    BAD_CREDENTIALS("AUTH-401-005", "邮箱或密码不正确");

    private final String code;
    private final String message;

    AuthErrorCode(String code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
}