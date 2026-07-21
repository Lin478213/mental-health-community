package cn.heartisland.common.redis.ratelimit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bounded in-process fallback used when the primary Redis rate limiter cannot accept
 * commands. Per {@code docs/plan.md} §6.11 the local store must:
 * <ul>
 *   <li>have a capacity ceiling so a Redis outage cannot grow state uncontrollably;</li>
 *   <li> Honour lazy expiry so windows cannot be entered with stale counters;</li>
 *   <li> Surface {@link RateLimitReason#FALLBACK_UNAVAILABLE} when over capacity so the
 *        caller can answer {@code 503} instead of silently admitting traffic.</li>
 * </ul>
 *
 * <p>This is a fixed-window counter keyed by the same caller-supplied key used for Redis.
 * It is intentionally simple: enough to ride out a short Redis blip without admitting
 * unbounded traffic, not a substitute for a real Redis cluster.
 */
public class LocalTokenBucketRateLimiter implements RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(LocalTokenBucketRateLimiter.class);

    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final long maxEntries;

    public LocalTokenBucketRateLimiter(long maxEntries) {
        if (maxEntries < 1) {
            throw new IllegalArgumentException("maxEntries must be >= 1");
        }
        this.maxEntries = maxEntries;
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
        long windowMillis = Math.max(1L, window.toMillis());
        long now = System.currentTimeMillis();

        Bucket bucket = buckets.computeIfAbsent(key, k -> {
            if (buckets.size() >= maxEntries) {
                // Capacity reached: refuse to install a NEW bucket so a Redis outage cannot
                // admit traffic for brand-new keys while the outage persists. Existing
                // buckets keep functioning and self-expire so the table eventually drains.
                pruneExpired(now);
                if (buckets.size() >= maxEntries) {
                    return null;
                }
            }
            return new Bucket(now, windowMillis);
        });
        if (bucket == null) {
            log.warn("Local rate-limiter fallback over capacity ({} entries) for key={}; returning FALLBACK_UNAVAILABLE",
                    buckets.size(), key);
            return RateLimitResult.fallbackUnavailable((windowMillis + 999L) / 1000L);
        }

        synchronized (bucket) {
            if (bucket.windowEnd <= now) {
                bucket.reset(now, windowMillis);
            }
            long current = bucket.counter.incrementAndGet();
            if (current <= limit) {
                return RateLimitResult.allowed((int) Math.max(0, limit - current));
            }
            long retryAfterSeconds = Math.max(1L, (bucket.windowEnd - now + 999L) / 1000L);
            return RateLimitResult.limited(0, retryAfterSeconds);
        }
    }

    /** Visible for tests. */
    int trackedEntries() {
        return buckets.size();
    }

    private void pruneExpired(long now) {
        // Avoid CME by using key iterator + remove; entries are lazily deleted.
        for (var it = buckets.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            if (e.getValue().windowEnd <= now) {
                it.remove();
            }
        }
    }

    private static final class Bucket {
        private final AtomicLong counter = new AtomicLong();
        private volatile long windowEnd;

        Bucket(long startMillis, long windowMillis) {
            reset(startMillis, windowMillis);
        }

        void reset(long startMillis, long windowMillis) {
            counter.set(0L);
            windowEnd = startMillis + windowMillis;
        }
    }
}