package cn.heartisland.common.redis.lock;

/**
 * Identifier returned by {@link DistributedLock#tryLock(String, java.time.Duration)}.
 *
 * <p>{@link #owner()} is intentionally not the caller's user id: it is a per-acquisition
 * opaque token (UUID-style) so releases and renewals are mutually authenticated even when
 * the same logical key is re-acquired across processes.
 */
public record LockHandle(String key, String owner) {

    public LockHandle {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("lock key must not be blank");
        }
        if (owner == null || owner.isBlank()) {
            throw new IllegalArgumentException("lock owner must not be blank");
        }
    }
}