package cn.heartisland.common.redis.ratelimit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Composing limiter that always tries the primary (Redis) implementation and falls through
 * to the {@link LocalTokenBucketRateLimiter} when Redis throws a {@link DataAccessException}
 * (Spring Data Redis' connection and command-stack exceptions all derive from it; in
 * practice {@code RedisConnectionFailureException}, {@code RedisCommandTimeoutException},
 * {@code RedisQueryTimeoutException}, etc. all qualify) or an {@link IllegalStateException}
 * surfaced by the Lua-script wrapper when the underlying connection is dropped mid-script.
 *
 * <p>This matches plan §6.11's mandate: Redis-unavailable → switch to a bounded local
 * bucket; local bucket over capacity → caller answers {@code 503} (this is signalled back
 * via {@link RateLimitReason#FALLBACK_UNAVAILABLE}).
 *
 * <p>A per-process failure counter tracks consecutive Redis failures; once the configured
 * threshold is exceeded the limiter skips Redis for a short cool-down to avoid hammering a
 * recovered-but-not-ready Redis with every request. Both thresholds are configured in
 * {@code CommonRedisProperties}.
 *
 * <p>Failure catch is {@link DataAccessException} — Spring Data Redis' connection failures
 * and command-stack exceptions all derive from it, so the wrapper catches both unavailable
 * Redis and command-timeout cases. Other {@link RuntimeException}s (e.g. argument bugs in
 * the caller's key) propagate as-is so they surface as real bugs rather than silently
 * triggering the fallback path.
 */
public class FallbackRateLimiter implements RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(FallbackRateLimiter.class);

    private final RateLimiter primary;
    private final RateLimiter fallback;
    private final int failThreshold;
    private final Duration coolDown;

    private final AtomicLong consecutiveFailures = new AtomicLong();
    private volatile long skipUntilMillis = 0L;

    public FallbackRateLimiter(RateLimiter primary, RateLimiter fallback,
                               int failThreshold, Duration coolDown) {
        if (failThreshold < 1) {
            throw new IllegalArgumentException("failThreshold must be >= 1");
        }
        if (coolDown == null || coolDown.isZero() || coolDown.isNegative()) {
            throw new IllegalArgumentException("coolDown must be positive");
        }
        this.primary = primary;
        this.fallback = fallback;
        this.failThreshold = failThreshold;
        this.coolDown = coolDown;
    }

    @Override
    public RateLimitResult tryAcquire(String key, int limit, Duration window) {
        long now = System.currentTimeMillis();
        if (now < skipUntilMillis) {
            return fallback.tryAcquire(key, limit, window);
        }
        try {
            RateLimitResult result = primary.tryAcquire(key, limit, window);
            consecutiveFailures.set(0L);
            return result;
        } catch (DataAccessException ex) {
            long fails = consecutiveFailures.incrementAndGet();
            if (fails >= failThreshold) {
                skipUntilMillis = now + coolDown.toMillis();
                log.warn("Redis rate limiter failed {} times consecutively; cooling down for {}",
                        fails, coolDown);
            } else {
                log.warn("Redis rate limiter failed ({}); falling back to local bucket: {}",
                        fails, ex.getMessage());
            }
            return fallback.tryAcquire(key, limit, window);
        }
    }

    /** Visible for tests. */
    long consecutiveFailures() {
        return consecutiveFailures.get();
    }
}