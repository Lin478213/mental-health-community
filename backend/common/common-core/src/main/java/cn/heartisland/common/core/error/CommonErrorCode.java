package cn.heartisland.common.core.error;

public enum CommonErrorCode implements ErrorCode {
    INVALID_ARGUMENT("COMMON-400-001", "请求参数不正确"),
    UNAUTHENTICATED("COMMON-401-001", "请先登录"),
    ACCESS_DENIED("COMMON-403-001", "你没有执行此操作的权限"),
    RESOURCE_NOT_FOUND("COMMON-404-001", "请求的内容不存在"),
    STATE_CONFLICT("COMMON-409-001", "当前状态不允许此操作"),
    RATE_LIMITED("COMMON-429-001", "操作过于频繁，请稍后再试"),
    INTERNAL_ERROR("COMMON-500-001", "服务暂时不可用，请稍后再试");

    private final String code;
    private final String message;

    CommonErrorCode(String code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override
    public String code() {
        return code;
    }

    @Override
    public String message() {
        return message;
    }
}
