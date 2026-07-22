package cn.heartisland.common.scheduling;

public class SchedulingException extends RuntimeException {
    private final SchedulingErrorCode errorCode;

    public SchedulingException(SchedulingErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public SchedulingException(SchedulingErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public SchedulingErrorCode errorCode() {
        return errorCode;
    }
}
