package cn.heartisland.common.redis.lock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-process fallback for {@link DistributedLock}. Used when Redis is unreachable (plan
 * §6.11). Bounded by {@code maxEntries}; over capacity we return {@link Optional#empty()}
 * so the caller can decide to defer or fail closed.
 *
 * <p>In-process locks only coordinate work that runs in this JVM. They are suitable for
 * single-instance dev (which the first version ships on) and for short Redis outages; in a
 * multi-instance deployment they degrade to per-instance mutual exclusion, which is
 * acceptable for the schedule/outbox-dispatch callers (C-09) that already rely on
 * database idempotency keys underneath.
 */
public class LocalMutexLock implements DistributedLock {

    private static final Logger log = LoggerFactory.getLogger(LocalMutexLock.class);

    private final ConcurrentHashMap<String, Holder> locks = new ConcurrentHashMap<>();
    private final long maxEntries;

    public LocalMutexLock(long maxEntries) {
        if (maxEntries < 1) {
            throw new IllegalArgumentException("maxEntries must be >= 1");
        }
        this.maxEntries = maxEntries;
    }

    @Override
    public synchronized Optional<LockHandle> tryLock(String key, Duration ttl) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("lock key must not be blank");
        }
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("ttl must be positive");
        }
        long now = System.currentTimeMillis();
        locks.values().removeIf(h -> h.expiredAt <= now);
        if (locks.size() >= maxEntries) {
            log.warn("Local mutex fallback over capacity ({}); refusing new lock for key={}",
                    locks.size(), key);
            return Optional.empty();
        }
        Holder existing = locks.get(key);
        if (existing != null && existing.expiredAt > now) {
            return Optional.empty();
        }
        String owner = UUID.randomUUID().toString();
        locks.put(key, new Holder(owner, now + ttl.toMillis()));
        return Optional.of(new LockHandle(key, owner));
    }

    @Override
    public boolean renew(LockHandle handle, Duration newTtl) {
        if (handle == null) {
            throw new IllegalArgumentException("handle must not be null");
        }
        if (newTtl == null || newTtl.isZero() || newTtl.isNegative()) {
            throw new IllegalArgumentException("newTtl must be positive");
        }
        long now = System.currentTimeMillis();
        Holder holder = locks.get(handle.key());
        if (holder == null || holder.expiredAt <= now || !holder.owner.equals(handle.owner())) {
            return false;
        }
        holder.expiredAt = now + newTtl.toMillis();
        return true;
    }

    @Override
    public void release(LockHandle handle) {
        if (handle == null) {
            throw new IllegalArgumentException("handle must not be null");
        }
        Holder holder = locks.get(handle.key());
        if (holder != null && holder.owner.equals(handle.owner())) {
            locks.remove(handle.key(), holder);
        }
    }

    /** Visible for tests. */
    int trackedEntries() {
        return locks.size();
    }

    private static final class Holder {
        final String owner;
        volatile long expiredAt;

        Holder(String owner, long expiredAt) {
            this.owner = owner;
            this.expiredAt = expiredAt;
        }
    }
}