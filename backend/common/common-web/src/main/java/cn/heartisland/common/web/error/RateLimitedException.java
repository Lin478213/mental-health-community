package cn.heartisland.common.web.error;

import cn.heartisland.common.core.error.ErrorCode;
import cn.heartisland.common.core.error.CommonErrorCode;

/**
 * Thrown when an upstream limiter (common-redis in C-05 or a local fallback) refuses an
 * incoming request. Maps to {@link CommonErrorCode#RATE_LIMITED} so the response carries
 * the stable {@code COMMON-429-001} code, the {@code Retry-After} header is set by the
 * global exception handler, and the message is business-language only.
 */
public class RateLimitedException extends BusinessException {

    private final long retryAfterSeconds;

    public RateLimitedException(long retryAfterSeconds) {
        super(CommonErrorCode.RATE_LIMITED, "rate limited");
        if (retryAfterSeconds < 0) {
            throw new IllegalArgumentException("retryAfterSeconds must not be negative");
        }
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public RateLimitedException(ErrorCode errorCode, long retryAfterSeconds) {
        super(errorCode, "rate limited");
        if (retryAfterSeconds < 0) {
            throw new IllegalArgumentException("retryAfterSeconds must not be negative");
        }
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}