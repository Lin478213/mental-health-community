package cn.heartisland.notification;

import cn.heartisland.common.core.error.ErrorCode;

public enum NotificationErrorCode implements ErrorCode {
    INVALID_REQUEST("NOTIFICATION-400-001", "通知请求参数不正确"),
    NOT_FOUND("NOTIFICATION-404-001", "通知不存在");

    private final String code;
    private final String message;

    NotificationErrorCode(String code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
}
