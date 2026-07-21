package cn.heartisland.common.redis.ratelimit;

/**
 * Reason recorded on a {@link RateLimitResult}.
 */
public enum RateLimitReason {
    /** The request is within the configured limit. */
    ALLOWED,
    /** The request exceeded the configured limit; caller should answer {@code 429}. */
    LIMIT_EXCEEDED,
    /**
     * Both the primary (Redis) and the local-fallback limiter are unable to enforce the
     * limit (Redis down and the local store has reached its capacity ceiling). Per
     * {@code docs/plan.md} §6.11, bounded write/auth endpoints must answer {@code 503}
     * — public reads and health checks stay available.
     */
    FALLBACK_UNAVAILABLE
}