package cn.heartisland.assessment;

import cn.heartisland.common.core.error.ErrorCode;

public enum AssessmentErrorCode implements ErrorCode {
    INVALID_REQUEST("ASSESSMENT-400-001", "量表答案不完整或格式不正确"),
    IDEMPOTENCY_CONFLICT("ASSESSMENT-409-001", "幂等键已用于其他测评请求"),
    SCALE_NOT_FOUND("ASSESSMENT-404-001", "量表不存在或暂未开放"),
    RESULT_NOT_FOUND("ASSESSMENT-404-002", "测评结果不存在"),
    RATE_LIMITED("ASSESSMENT-429-001", "操作过于频繁，请稍后再试"),
    LIMITER_UNAVAILABLE("ASSESSMENT-503-001", "服务暂时无法安全处理提交，请稍后再试");

    private final String code;
    private final String message;

    AssessmentErrorCode(String code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
}
