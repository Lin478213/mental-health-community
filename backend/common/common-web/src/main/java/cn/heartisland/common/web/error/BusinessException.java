package cn.heartisland.common.web.error;

import cn.heartisland.common.core.error.ErrorCode;

import java.util.Objects;

/**
 * Base runtime exception that carries a stable {@link ErrorCode}. Business modules extend
 * this class with their own domain-specific subclasses; common-web's global exception
 * handler resolves the code straight onto {@link cn.heartisland.common.core.response.ApiResponse}.
 *
 * <p>The exception message stored on the super class is the developer-facing detail used
 * for log correlation; the user-facing message comes from {@link ErrorCode#message()} so
 * callers cannot leak stack traces, SQL fragments, or internal class names through the
 * published response.
 */
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    public BusinessException(ErrorCode errorCode) {
        super(errorCode.message());
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode must not be null");
    }

    public BusinessException(ErrorCode errorCode, String detail) {
        super(detail);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode must not be null");
    }

    public BusinessException(ErrorCode errorCode, String detail, Throwable cause) {
        super(detail, cause);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode must not be null");
    }

    public ErrorCode errorCode() {
        return errorCode;
    }
}