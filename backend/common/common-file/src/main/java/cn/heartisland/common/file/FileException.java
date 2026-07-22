package cn.heartisland.common.file;

public class FileException extends RuntimeException {

    private final FileErrorCode errorCode;

    public FileException(FileErrorCode errorCode, String detail) {
        super(detail);
        this.errorCode = errorCode;
    }

    public FileException(FileErrorCode errorCode, String detail, Throwable cause) {
        super(detail, cause);
        this.errorCode = errorCode;
    }

    public FileErrorCode errorCode() {
        return errorCode;
    }
}
