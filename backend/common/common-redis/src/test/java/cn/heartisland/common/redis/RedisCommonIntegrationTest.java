package cn.heartisland.common.redis;

import cn.heartisland.common.redis.lock.DistributedLock;
import cn.heartisland.common.redis.lock.LockHandle;
import cn.heartisland.common.redis.ratelimit.RateLimitReason;
import cn.heartisland.common.redis.ratelimit.RateLimitResult;
import cn.heartisland.common.redis.ratelimit.RateLimiter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests {@code common-redis} against a real Redis 7 container, mirroring the
 * {@code redis:7-alpine} image pinned in {@code docker-compose.yml} so the local dev
 * composition and the test stack exercise the same Redis series.
 */
@Testcontainers
@SpringBootTest(classes = RedisCommonIntegrationTest.TestApplication.class)
@ActiveProfiles("test")
class RedisCommonIntegrationTest {

    @Container
    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS =
            new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class TestApplication {
        // Pulls in Spring Boot Redis auto-configuration plus our CommonRedisAutoConfiguration.
    }

    @Autowired
    private RateLimiter rateLimiter;

    @Autowired
    private DistributedLock lock;

    @Test
    void rateLimiterAllowsUpToLimitThenRefuses() {
        String key = "test:auth:login:" + System.nanoTime();
        for (int i = 0; i < 5; i++) {
            RateLimitResult r = rateLimiter.tryAcquire(key, 5, Duration.ofSeconds(60));
            assertThat(r.allowed()).isTrue();
            assertThat(r.reason()).isEqualTo(RateLimitReason.ALLOWED);
            assertThat(r.remaining()).isBetween(0, 5);
        }
        RateLimitResult refused = rateLimiter.tryAcquire(key, 5, Duration.ofSeconds(60));
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.reason()).isEqualTo(RateLimitReason.LIMIT_EXCEEDED);
        assertThat(refused.retryAfterSeconds()).isPositive();
    }

    @Test
    void rateLimiterResetsAfterWindowExpires() throws InterruptedException {
        String key = "test:short:" + System.nanoTime();
        RateLimitResult r = rateLimiter.tryAcquire(key, 5, Duration.ofSeconds(1));
        assertThat(r.allowed()).isTrue();
        // Wait beyond the window TTL; the next INCR establishes a fresh bucket.
        Thread.sleep(1_300L);
        RateLimitResult r2 = rateLimiter.tryAcquire(key, 5, Duration.ofSeconds(1));
        assertThat(r2.allowed()).isTrue();
        assertThat(r2.remaining()).isEqualTo(4);
    }

    @Test
    void distributedLockHasExclusiveOwnership() {
        String key = "lock:test:" + System.nanoTime();
        Optional<LockHandle> first = lock.tryLock(key, Duration.ofSeconds(30));
        assertThat(first).isPresent();
        try {
            Optional<LockHandle> second = lock.tryLock(key, Duration.ofSeconds(30));
            assertThat(second).as("second acquire must be rejected while first holds the lock").isEmpty();
            assertThat(lock.renew(first.get(), Duration.ofSeconds(60))).isTrue();
        } finally {
            lock.release(first.get());
        }
        Optional<LockHandle> afterRelease = lock.tryLock(key, Duration.ofSeconds(30));
        assertThat(afterRelease).as("reacquire after release must succeed").isPresent();
        lock.release(afterRelease.get());
    }

    @Test
    void distributedLockRenewFailsForReleasedLock() {
        String key = "lock:renew:" + System.nanoTime();
        Optional<LockHandle> handle = lock.tryLock(key, Duration.ofSeconds(30));
        assertThat(handle).isPresent();
        lock.release(handle.get());
        assertThat(lock.renew(handle.get(), Duration.ofSeconds(30))).isFalse();
    }

    @Test
    void distributedLockReleaseIsOwnerChecked() {
        String key = "lock:owner:" + System.nanoTime();
        Optional<LockHandle> first = lock.tryLock(key, Duration.ofSeconds(30));
        assertThat(first).isPresent();
        // A foreign owner token cannot release this lock.
        LockHandle foreign = new LockHandle(key, "00000000-0000-0000-0000-000000000000");
        lock.release(foreign);
        Optional<LockHandle> stillHeld = lock.tryLock(key, Duration.ofSeconds(30));
        assertThat(stillHeld).as("foreign release must not drop the lock").isEmpty();
        lock.release(first.get());
    }
}