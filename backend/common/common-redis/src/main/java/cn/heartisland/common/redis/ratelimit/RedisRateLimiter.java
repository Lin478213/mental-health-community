package cn.heartisland.common.redis.ratelimit;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;

/**
 * Fixed-window rate limiter backed by Redis. Uses a single INCR + EXPIRE Lua script so the
 * counter increment and the window setup happen atomically; there is no risk of leaking
 * uncapped keys when the first INCR succeeds but the EXPIRE fails.
 *
 * <p>Returns {@link RateLimitReason#LIMIT_EXCEEDED} with the live TTL as {@code retryAfterSeconds}
 * when over the limit, and {@link RateLimitReason#ALLOWED} otherwise.
 *
 * <p>Connection failures (Redis unreachable, command timeout) must be handled upstream by
 * {@link FallbackRateLimiter}; this implementation lets the Spring Data Redis exception bubble
 * up so the fallback wrapper has a consistent signal.
 */
public class RedisRateLimiter implements RateLimiter {

    /**
     * Returns: {@code { current_count, ttl_seconds }}.
     * Establishes the window on the first INCR so a stuck bucket cannot outlive its window.
     */
    private static final String LUA = """
            local current = redis.call('INCR', KEYS[1])
            if current == 1 then
              redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1]))
            end
            local ttl = redis.call('TTL', KEYS[1])
            if ttl < 0 then
              ttl = tonumber(ARGV[1])
            end
            return { current, ttl }
            """;

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> SCRIPT = new DefaultRedisScript<>(LUA, List.class);

    private final StringRedisTemplate redis;

    public RedisRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public RateLimitResult tryAcquire(String key, int limit, Duration window) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("rate limit key must not be blank");
        }
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be >= 1");
        }
        if (window == null || window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException("window must be positive");
        }
        long windowSeconds = Math.max(1L, window.toSeconds());
        @SuppressWarnings("unchecked")
        List<Object> result = redis.execute(SCRIPT, List.of(key), String.valueOf(windowSeconds));
        if (result == null || result.size() != 2) {
            // Spring Data Redis can return null if the connection is closed mid-script;
            // surface it as a connection failure for the fallback wrapper.
            throw new IllegalStateException("Redis rate limiter script returned no result");
        }
        long current = toLong(result.get(0));
        long ttl = toLong(result.get(1));
        if (current <= limit) {
            return RateLimitResult.allowed((int) Math.max(0, limit - current));
        }
        return RateLimitResult.limited((int) Math.max(0, limit - current), ttl);
    }

    private static long toLong(Object o) {
        if (o == null) return 0L;
        if (o instanceof Number n) return n.longValue();
        return Long.parseLong(o.toString());
    }
}