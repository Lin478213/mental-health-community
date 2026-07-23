package cn.heartisland.user;

import cn.heartisland.common.core.error.ErrorCode;

public enum UserErrorCode implements ErrorCode {
    EMAIL_ALREADY_REGISTERED("USER-409-001", "该邮箱已注册"),
    ACCOUNT_NOT_FOUND("USER-404-001", "用户不存在"),
    ACCOUNT_DISABLED("USER-403-001", "账号不可用"),
    INVALID_CREDENTIALS("USER-401-001", "邮箱或密码错误"),
    CURRENT_PASSWORD_INVALID("USER-401-002", "当前密码错误"),
    TEMPORARY_PASSWORD_EXPIRED("USER-401-003", "临时密码已过期，请联系管理员重新设置"),
    VOLUNTEER_APPLICATION_NOT_FOUND("USER-404-002", "志愿者申请不存在"),
    VOLUNTEER_APPLICATION_CONFLICT("USER-409-002", "志愿者申请状态已变化"),
    VOLUNTEER_APPLICATION_INVALID("USER-400-001", "志愿者申请内容不正确");

    private final String code;
    private final String message;

    UserErrorCode(String code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
}
