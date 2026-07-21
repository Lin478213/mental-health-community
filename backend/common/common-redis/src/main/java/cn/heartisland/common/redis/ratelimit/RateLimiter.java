package cn.heartisland.common.redis.ratelimit;

import java.time.Duration;

/**
 * Fixed-window rate limiter abstraction used by the heart-island business modules for the
 * controls listed in {@code docs/plan.md} section 6.11 (login, registration, posting,
 * commenting, messaging, reporting, appointment, websocket handshake, ...).
 *
 * <p>Implementations:
 * <ul>
 *   <li>{@link RedisRateLimiter} — primary, backed by a Lua INCR+EXPIRE script on Redis.</li>
 *   <li>{@link LocalTokenBucketRateLimiter} — fallback for when Redis is unavailable; a
 *       bounded in-memory windowed counter with lazy expiry and a hard capacity ceiling so
 *       it cannot mask an outage by growing unbounded (plan §6.11 fail-close rule).</li>
 *   <li>{@link FallbackRateLimiter} — combines the two: try Redis, fall through to local on
 *       Redis connection failures; surfaces {@link RateLimitReason#FALLBACK_UNAVAILABLE}
 *       when the local limiter is over capacity so callers can return {@code 503}.</li>
 * </ul>
 *
 * <p>Callers must not rely on a successful {@code tryAcquire} result to authorise writes; it
 * only marks the request as within rate limits. Authoritative persistence correctness
 * (e.g. appointment uniqueness, message deduplication) stays on MySQL locks/unique checks
 * per plan §6.7 and §6.11.
 */
public interface RateLimiter {

    /**
     * Attempt to consume one unit from the bucket identified by {@code key}.
     *
     * @param key    stable, caller-namespaced key (e.g. {@code "auth:login:ip+email:..."}).
     * @param limit  maximum units allowed within {@code window}; must be {@code >= 1}.
     * @param window sliding is not implemented; this is the fixed-window length; must be positive.
     * @return result with remaining quota, retry-after hint and the {@link RateLimitReason};
     *         never {@code null}.
     */
    RateLimitResult tryAcquire(String key, int limit, Duration window);
}