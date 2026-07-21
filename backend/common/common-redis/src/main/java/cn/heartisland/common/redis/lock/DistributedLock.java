package cn.heartisland.common.redis.lock;

import java.time.Duration;
import java.util.Optional;

/**
 * Short-lived mutex intended for the use cases listed in {@code docs/plan.md} sections 6.7
 * and 6.10: distributed scheduling (C-09 rolling slot generation, anonymous message
 * cleanup, outbox dispatch), and ad-hoc short-lived coordination.
 *
 * <p>Plan §6.7 explicitly forbids using Redis locks to gate appointment uniqueness or any
 * correctness-critical write; those guarantees stay on MySQL row locks. Implementations of
 * this interface are best-effort: TTL-protected, owner-checked, but not a substitute for
 * the database when correctness is the requirement.
 *
 * <p>The returned {@link LockHandle} is owned by the caller for the duration of an
 * operation; {@link #release(LockHandle)} is the only safe way to drop the lock and
 * implementations WILL ignore a release whose owner token no longer matches.
 */
public interface DistributedLock {

    /**
     * Try to acquire {@code key} for {@code ttl}. On success, returns a handle holding the
     * caller-supplied (or implementation-generated) owner token so releases and renewals
     * stay mutually authenticated.
     *
     * @param key    caller-namespaced lock key (e.g. {@code "schedule:generate:counselor:1001"}).
     * @param ttl    lock time-to-live; must be positive; longer than the expected critical section.
     * @return the acquired handle, or {@link Optional#empty()} when the key is already held.
     */
    Optional<LockHandle> tryLock(String key, Duration ttl);

    /**
     * Renew the lock to the new TTL. Returns {@code true} when the caller still owns the
     * lock; {@code false} when the lock has expired or been taken by another owner, in
     * which case the caller must stop using the critical section.
     */
    boolean renew(LockHandle handle, Duration newTtl);

    /**
     * Release the lock iff the owner token still matches. No-op for an already-expired
     * or already-released lock.
     */
    void release(LockHandle handle);
}