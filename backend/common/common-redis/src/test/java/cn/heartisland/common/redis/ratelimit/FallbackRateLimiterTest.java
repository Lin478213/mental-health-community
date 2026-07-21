package cn.heartisland.common.redis.ratelimit;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Validates the {@link FallbackRateLimiter} coordination logic without spinning up a Spring
 * context: a Mockito-backed primary that throws {@link DataAccessResourceFailureException}
 * (a concrete {@link org.springframework.dao.DataAccessException}) simulates Redis being
 * unreachable, and a real {@link LocalTokenBucketRateLimiter} serves as the fallback so the
 * assertions exercise end-to-end behaviour of the composing wrapper.
 *
 * <p>Plan §6.11 verification: Redis unavailable → bounded local bucket; over capacity →
 * {@link RateLimitReason#FALLBACK_UNAVAILABLE}.
 */
class FallbackRateLimiterTest {

    private static final Duration WINDOW = Duration.ofSeconds(60);

    @Test
    void fallsBackToLocalOnRedisDataAccessException() {
        RateLimiter primary = throwingPrimary();
        LocalTokenBucketRateLimiter fallback = new LocalTokenBucketRateLimiter(100);
        FallbackRateLimiter limiter = new FallbackRateLimiter(primary, fallback, 3, Duration.ofSeconds(60));

        RateLimitResult r = limiter.tryAcquire("k1", 5, WINDOW);
        assertThat(r.allowed()).isTrue();
        assertThat(r.reason()).isEqualTo(RateLimitReason.ALLOWED);
    }

    @Test
    void resetsFailureCounterOnSuccessAfterRecovery() {
        RateLimiter primary = mock(RateLimiter.class);
        when(primary.tryAcquire(anyString(), anyInt(), any(Duration.class)))
                .thenThrow(new DataAccessResourceFailureException("down"))
                .thenReturn(RateLimitResult.allowed(4))
                .thenReturn(RateLimitResult.allowed(3));
        LocalTokenBucketRateLimiter fallback = new LocalTokenBucketRateLimiter(100);
        FallbackRateLimiter limiter = new FallbackRateLimiter(primary, fallback, 3, Duration.ofSeconds(60));

        // First call: Redis throws → fallback handles.
        assertThat(limiter.tryAcquire("k", 5, WINDOW).allowed()).isTrue();
        assertThat(limiter.consecutiveFailures()).isEqualTo(1L);
        // Second call: Redis recovers → counter resets.
        assertThat(limiter.tryAcquire("k", 5, WINDOW).allowed()).isTrue();
        assertThat(limiter.consecutiveFailures()).isZero();
        assertThat(limiter.tryAcquire("k", 5, WINDOW).allowed()).isTrue();
    }

    @Test
    void entersCoolDownAfterThresholdAndSkipsPrimary() {
        RateLimiter primary = mock(RateLimiter.class);
        when(primary.tryAcquire(anyString(), anyInt(), any(Duration.class)))
                .thenThrow(new DataAccessResourceFailureException("down"));
        LocalTokenBucketRateLimiter fallback = new LocalTokenBucketRateLimiter(100);
        FallbackRateLimiter limiter = new FallbackRateLimiter(primary, fallback, 2, Duration.ofSeconds(60));

        // Two failures reach the threshold and arm the cool-down.
        limiter.tryAcquire("k", 5, WINDOW);
        limiter.tryAcquire("k", 5, WINDOW);
        assertThat(limiter.consecutiveFailures()).isEqualTo(2L);

        // Third call: cool-down active → primary not invoked, fallback handles.
        limiter.tryAcquire("k", 5, WINDOW);
        // Only the first two calls reached the primary; the third was skipped.
        verify(primary, times(2)).tryAcquire(anyString(), anyInt(), any(Duration.class));
    }

    @Test
    void rethrowsNonDataAccessExceptions() {
        RateLimiter primary = mock(RateLimiter.class);
        when(primary.tryAcquire(anyString(), anyInt(), any(Duration.class)))
                .thenThrow(new IllegalStateException("not a redis failure"));
        RateLimiter fallbackSpy = mock(RateLimiter.class);
        FallbackRateLimiter limiter = new FallbackRateLimiter(
                primary, fallbackSpy, 3, Duration.ofSeconds(60));

        assertThatThrownBy(() -> limiter.tryAcquire("k", 5, WINDOW))
                .isInstanceOf(IllegalStateException.class);
        // Non-Redis exception must not trigger fallback — primary failure propagates as-is.
        verifyNoInteractions(fallbackSpy);
    }

    @Test
    void surfacesFallbackUnavailableWhenLocalBucketIsFull() {
        RateLimiter primary = throwingPrimary();
        // Capacity of 1 → first distinct key fills the table; a second distinct key must
        // surface FALLBACK_UNAVAILABLE since fallback cannot install a new bucket.
        LocalTokenBucketRateLimiter fallback = new LocalTokenBucketRateLimiter(1);
        FallbackRateLimiter limiter = new FallbackRateLimiter(primary, fallback, 3, Duration.ofSeconds(60));

        // First call installs the single bucket and is allowed.
        limiter.tryAcquire("k-a", 5, WINDOW);
        // Second distinct key cannot be installed → FALLBACK_UNAVAILABLE.
        RateLimitResult refused = limiter.tryAcquire("k-b", 5, WINDOW);
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.reason()).isEqualTo(RateLimitReason.FALLBACK_UNAVAILABLE);
    }

    private static RateLimiter throwingPrimary() {
        RateLimiter primary = mock(RateLimiter.class);
        when(primary.tryAcquire(anyString(), anyInt(), any(Duration.class)))
                .thenThrow(new DataAccessResourceFailureException("redis unreachable"));
        return primary;
    }
}