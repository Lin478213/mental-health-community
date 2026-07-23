package cn.heartisland.moderation;

import cn.heartisland.common.core.error.ErrorCode;

public enum ModerationErrorCode implements ErrorCode {
    REPORT_INVALID("MODERATION-400-001", "举报内容不正确"),
    CASE_NOT_FOUND("MODERATION-404-001", "审核项不存在"),
    CASE_CONFLICT("MODERATION-409-001", "该审核项已被处理"),
    TARGET_NOT_FOUND("MODERATION-404-002", "举报目标不存在"),
    MODERATION_ACCESS_DENIED("MODERATION-403-001", "你没有处理该审核项的权限"),
    SANCTION_INVALID("MODERATION-400-002", "处置时长或理由不正确"),
    CRISIS_NOT_FOUND("MODERATION-404-003", "危机事件不存在");

    private final String code;
    private final String message;

    ModerationErrorCode(String code, String message) { this.code = code; this.message = message; }
    @Override public String code() { return code; }
    @Override public String message() { return message; }
}
