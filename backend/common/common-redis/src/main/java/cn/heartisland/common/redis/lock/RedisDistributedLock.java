package cn.heartisland.common.redis.lock;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Redis-backed implementation of {@link DistributedLock} using {@code SET key value NX PX ttl}
 * for acquisition and Lua scripts for owner-checked release and renewal. Owner tokens are
 * per-acquisition UUIDs so a stale holder cannot release or renew a key that has since been
 * acquired by a different process.
 *
 * <p>Connection failures bubble up; wrap with {@link FallbackDistributedLock} for the local
 * fallback path described in plan §6.11.
 */
public class RedisDistributedLock implements DistributedLock {

    private static final String RELEASE_LUA = """
            if redis.call('GET', KEYS[1]) == ARGV[1] then
              return redis.call('DEL', KEYS[1])
            end
            return 0
            """;

    private static final String RENEW_LUA = """
            if redis.call('GET', KEYS[1]) == ARGV[1] then
              return redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[2]))
            end
            return 0
            """;

    @SuppressWarnings("rawtypes")
    private static final RedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>(RELEASE_LUA, Long.class);

    @SuppressWarnings("rawtypes")
    private static final RedisScript<Long> RENEW_SCRIPT = new DefaultRedisScript<>(RENEW_LUA, Long.class);

    private final StringRedisTemplate redis;

    public RedisDistributedLock(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Optional<LockHandle> tryLock(String key, Duration ttl) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("lock key must not be blank");
        }
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("ttl must be positive");
        }
        String owner = UUID.randomUUID().toString();
        Boolean acquired = redis.opsForValue().setIfAbsent(key, owner, ttl);
        if (Boolean.TRUE.equals(acquired)) {
            return Optional.of(new LockHandle(key, owner));
        }
        return Optional.empty();
    }

    @Override
    public boolean renew(LockHandle handle, Duration newTtl) {
        if (handle == null) {
            throw new IllegalArgumentException("handle must not be null");
        }
        if (newTtl == null || newTtl.isZero() || newTtl.isNegative()) {
            throw new IllegalArgumentException("newTtl must be positive");
        }
        Long result = redis.execute(RENEW_SCRIPT, List.of(handle.key()),
                handle.owner(), String.valueOf(newTtl.toMillis()));
        return result != null && result > 0L;
    }

    @Override
    public void release(LockHandle handle) {
        if (handle == null) {
            throw new IllegalArgumentException("handle must not be null");
        }
        redis.execute(RELEASE_SCRIPT, List.of(handle.key()), handle.owner());
    }
}