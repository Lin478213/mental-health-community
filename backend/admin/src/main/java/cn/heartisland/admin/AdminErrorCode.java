package cn.heartisland.admin;

import cn.heartisland.common.core.error.ErrorCode;

public enum AdminErrorCode implements ErrorCode {
    INVALID_REQUEST("ADMIN-400-001", "后台请求参数不正确"),
    NOT_FOUND("ADMIN-404-001", "后台资源不存在"),
    CONFLICT("ADMIN-409-001", "后台资源状态已变化"),
    ACCESS_DENIED("ADMIN-403-001", "没有后台操作权限");

    private final String code;
    private final String message;

    AdminErrorCode(String code, String message) { this.code = code; this.message = message; }
    @Override public String code() { return code; }
    @Override public String message() { return message; }
}
