package cn.heartisland.messaging;

import cn.heartisland.common.core.error.ErrorCode;

public enum MessagingErrorCode implements ErrorCode {
    REQUEST_INVALID("MESSAGE-400-001", "私信请求内容不正确"),
    REQUEST_NOT_FOUND("MESSAGE-404-001", "私信请求不存在"),
    CONVERSATION_NOT_FOUND("MESSAGE-404-002", "会话不存在"),
    MESSAGE_NOT_FOUND("MESSAGE-404-003", "消息不存在"),
    REQUEST_CONFLICT("MESSAGE-409-001", "私信请求状态已变化"),
    CONVERSATION_CLOSED("MESSAGE-409-002", "会话已关闭"),
    ACCESS_DENIED("MESSAGE-403-001", "你不是该会话参与者"),
    BLOCKED("MESSAGE-403-002", "该用户已被屏蔽");
    private final String code;
    private final String message;
    MessagingErrorCode(String code, String message) { this.code = code; this.message = message; }
    @Override public String code() { return code; }
    @Override public String message() { return message; }
}
