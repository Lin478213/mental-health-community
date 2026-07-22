package cn.heartisland.common.file;

import cn.heartisland.common.core.error.ErrorCode;

public enum FileErrorCode implements ErrorCode {
    FILE_TOO_LARGE("FILE-413-001", "文件大小超过限制"),
    FILE_TYPE_UNSUPPORTED("FILE-415-001", "文件类型不支持"),
    FILE_ACCESS_DENIED("FILE-403-001", "你没有访问此文件的权限"),
    FILE_NOT_FOUND("FILE-404-001", "文件不存在"),
    FILE_STATE_CONFLICT("FILE-409-001", "文件状态不允许此操作"),
    FILE_STORAGE_FAILED("FILE-500-001", "文件存储暂时不可用");

    private final String code;
    private final String message;

    FileErrorCode(String code, String message) {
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
