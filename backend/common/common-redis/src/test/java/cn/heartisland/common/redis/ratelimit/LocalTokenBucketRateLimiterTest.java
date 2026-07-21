package cn.heartisland.common.redis.ratelimit;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalTokenBucketRateLimiterTest {

    @Test
    void allowsUpToLimitThenRefuses() {
        LocalTokenBucketRateLimiter limiter = new LocalTokenBucketRateLimiter(100);
        String key = "k1";
        for (int i = 0; i < 4; i++) {
            RateLimitResult r = limiter.tryAcquire(key, 4, Duration.ofSeconds(60));
            assertThat(r.allowed()).isTrue();
            assertThat(r.reason()).isEqualTo(RateLimitReason.ALLOWED);
            assertThat(r.remaining()).isEqualTo(4 - i - 1);
        }
        RateLimitResult refused = limiter.tryAcquire(key, 4, Duration.ofSeconds(60));
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.reason()).isEqualTo(RateLimitReason.LIMIT_EXCEEDED);
        assertThat(refused.retryAfterSeconds()).isPositive();
    }

    @Test
    void refusesNewKeysOnceCapacityReached() {
        LocalTokenBucketRateLimiter limiter = new LocalTokenBucketRateLimiter(2);
        assertThat(limiter.tryAcquire("k-a", 5, Duration.ofSeconds(60)).reason())
                .isEqualTo(RateLimitReason.ALLOWED);
        assertThat(limiter.tryAcquire("k-b", 5, Duration.ofSeconds(60)).reason())
                .isEqualTo(RateLimitReason.ALLOWED);
        RateLimitResult refused = limiter.tryAcquire("k-c", 5, Duration.ofSeconds(60));
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.reason()).isEqualTo(RateLimitReason.FALLBACK_UNAVAILABLE);
    }

    @Test
    void rejectsBlankKeyAndBadArgs() {
        LocalTokenBucketRateLimiter limiter = new LocalTokenBucketRateLimiter(10);
        assertThatThrownBy(() -> limiter.tryAcquire("", 1, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> limiter.tryAcquire("ok", 0, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> limiter.tryAcquire("ok", 1, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void windowResetsAfterWait() throws InterruptedException {
        LocalTokenBucketRateLimiter limiter = new LocalTokenBucketRateLimiter(10);
        String key = "win";
        limiter.tryAcquire(key, 2, Duration.ofMillis(200));
        limiter.tryAcquire(key, 2, Duration.ofMillis(200));
        RateLimitResult refused = limiter.tryAcquire(key, 2, Duration.ofMillis(200));
        assertThat(refused.allowed()).isFalse();
        Thread.sleep(250);
        RateLimitResult after = limiter.tryAcquire(key, 2, Duration.ofMillis(200));
        assertThat(after.allowed()).isTrue();
    }
}