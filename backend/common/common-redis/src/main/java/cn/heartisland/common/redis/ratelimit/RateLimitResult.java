package cn.heartisland.common.redis.ratelimit;

/**
 * Outcome of a single {@link RateLimiter#tryAcquire(String, int, java.time.Duration)} call.
 *
 * <p>{@link #allowed()} is the authoritative gate. {@link #reason()} lets the caller
 * distinguish "limit exceeded" (still answer with {@code 429 + Retry-After}) from
 * "service unavailable" (plan §6.11: bounded write/auth endpoints must answer {@code 503}
 * when both Redis and the local fallback are unable to enforce the limit).
 *
 * @param remaining         units still allowed within the current window; never negative.
 * @param retryAfterSeconds suggested {@code Retry-After} value for a {@code 429} response;
 *                          {@code 0} when allowed or when the caller should compute its own
 *                          value from {@link #remaining()}.
 * @param reason            the rule that drove the decision; never {@code null}.
 */
public record RateLimitResult(boolean allowed, int remaining, long retryAfterSeconds, RateLimitReason reason) {

    public RateLimitResult {
        if (remaining < 0) {
            throw new IllegalArgumentException("remaining must be >= 0");
        }
        if (retryAfterSeconds < 0) {
            throw new IllegalArgumentException("retryAfterSeconds must be >= 0");
        }
        if (reason == null) {
            throw new IllegalArgumentException("reason must not be null");
        }
        if (reason == RateLimitReason.ALLOWED && !allowed) {
            throw new IllegalArgumentException("ALLOWED reason must accompany allowed=true");
        }
    }

    public static RateLimitResult allowed(int remaining) {
        return new RateLimitResult(true, remaining, 0L, RateLimitReason.ALLOWED);
    }

    public static RateLimitResult limited(int remaining, long retryAfterSeconds) {
        return new RateLimitResult(false, remaining, retryAfterSeconds, RateLimitReason.LIMIT_EXCEEDED);
    }

    public static RateLimitResult fallbackUnavailable(long retryAfterSeconds) {
        return new RateLimitResult(false, 0, retryAfterSeconds, RateLimitReason.FALLBACK_UNAVAILABLE);
    }
}