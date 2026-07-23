package cn.heartisland.counseling;

import cn.heartisland.common.core.error.ErrorCode;

public enum CounselingErrorCode implements ErrorCode {
    INVALID_REQUEST("COUNSELING-400-001", "咨询师申请或排班参数不正确"),
    APPLICATION_NOT_FOUND("COUNSELING-404-001", "咨询师申请不存在"),
    COUNSELOR_NOT_FOUND("COUNSELING-404-002", "咨询师不存在"),
    RULE_NOT_FOUND("COUNSELING-404-003", "排班规则不存在"),
    SLOT_NOT_FOUND("COUNSELING-404-004", "时间槽不存在"),
    APPLICATION_CONFLICT("COUNSELING-409-003", "咨询师认证状态已变化"),
    SCHEDULE_CONFLICT("COUNSELING-409-002", "排班规则或时间槽已变化"),
    APPOINTMENT_CONFLICT("COUNSELING-409-001", "时间槽已被占用或预约状态冲突"),
    APPOINTMENT_NOT_FOUND("COUNSELING-404-005", "预约不存在"),
    CONSULTATION_NOT_FOUND("COUNSELING-404-006", "咨询会话不存在"),
    CONSULTATION_CONFLICT("COUNSELING-409-004", "咨询会话状态已变化"),
    REVIEW_CONFLICT("COUNSELING-409-005", "评价已提交或已回复"),
    ACCESS_DENIED("COUNSELING-403-001", "无权访问该咨询师资源");

    private final String code;
    private final String message;

    CounselingErrorCode(String code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
}
