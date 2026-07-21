package cn.heartisland.common.redis.lock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Combines {@link RedisDistributedLock} (primary) and {@link LocalMutexLock} (fallback) in
 * the same shape as {@link cn.heartisland.common.redis.ratelimit.FallbackRateLimiter}.
 *
 * <p>Once the threshold of consecutive Redis failures is reached, the wrapper skips Redis
 * for a short cool-down so a still-recovering instance is not hammered.
 *
 * <p>Ownership note: a lock acquired in the Redis layer can never be released by the local
 * layer; the fallback wrapper treats a fallthrough call as a fresh acquisition so it never
 * mixes state across implementations — {@link DataAccessException} is presumed to mean the
 * Redis path did not successfully mutate state.
 */
public class FallbackDistributedLock implements DistributedLock {

    private static final Logger log = LoggerFactory.getLogger(FallbackDistributedLock.class);

    private final DistributedLock primary;
    private final DistributedLock fallback;
    private final int failThreshold;
    private final Duration coolDown;

    private final AtomicLong consecutiveFailures = new AtomicLong();
    private volatile long skipUntilMillis = 0L;

    public FallbackDistributedLock(DistributedLock primary, DistributedLock fallback,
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
    public Optional<LockHandle> tryLock(String key, Duration ttl) {
        long now = System.currentTimeMillis();
        if (now < skipUntilMillis) {
            return fallback.tryLock(key, ttl);
        }
        try {
            Optional<LockHandle> acquired = primary.tryLock(key, ttl);
            consecutiveFailures.set(0L);
            return acquired;
        } catch (DataAccessException ex) {
            long fails = consecutiveFailures.incrementAndGet();
            if (fails >= failThreshold) {
                skipUntilMillis = now + coolDown.toMillis();
                log.warn("Redis lock failed {} times consecutively; cooling down for {}",
                        fails, coolDown);
            } else {
                log.warn("Redis lock failed ({}) for key={}; falling back to local: {}",
                        fails, key, ex.getMessage());
            }
            return fallback.tryLock(key, ttl);
        }
    }

    @Override
    public boolean renew(LockHandle handle, Duration newTtl) {
        long now = System.currentTimeMillis();
        if (now < skipUntilMillis) {
            return fallback.renew(handle, newTtl);
        }
        try {
            boolean renewed = primary.renew(handle, newTtl);
            consecutiveFailures.set(0L);
            return renewed;
        } catch (DataAccessException ex) {
            long fails = consecutiveFailures.incrementAndGet();
            if (fails >= failThreshold) {
                skipUntilMillis = now + coolDown.toMillis();
            }
            log.warn("Redis lock renew failed ({}) for key={}; falling back: {}",
                    fails, handle.key(), ex.getMessage());
            return fallback.renew(handle, newTtl);
        }
    }

    @Override
    public void release(LockHandle handle) {
        // Try the primary first; releasing on either stack is safe because the lock won't be
        // reused without an owner-token match.
        long now = System.currentTimeMillis();
        if (now < skipUntilMillis) {
            fallback.release(handle);
            return;
        }
        try {
            primary.release(handle);
            consecutiveFailures.set(0L);
        } catch (DataAccessException ex) {
            long fails = consecutiveFailures.incrementAndGet();
            if (fails >= failThreshold) {
                skipUntilMillis = now + coolDown.toMillis();
            }
            fallback.release(handle);
        }
    }
}