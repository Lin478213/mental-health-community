package cn.heartisland.common.redis.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Configuration for {@code common-redis}. Sits behind the auto-configuration surfaced
 * through {@code META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports}.
 *
 * <p>Defaults reflect {@code docs/plan.md} §6.11 baseline rate-limit values. They are
 * defaults only — business modules override them through {@code application.yml} or
 * process environment. Rate limits are intentionally NOT enforced from this module; the
 * plan mandates that enforcement lives in the business modules per their own routes.
 */
@ConfigurationProperties(prefix = "heart-island.redis")
public class CommonRedisProperties {

    /**
     * When Redis is unavailable, fall through to a bounded in-memory limiter / lock instead
     * of throwing. Matches §6.11 ("switch to a bounded local bucket ..."). Setting this to
     * {@code false} makes a Redis outage surface as a {@code 503}-causing exception.
     */
    private boolean fallbackEnabled = true;

    /**
     * Maximum number of distinct rate-limit keys the local fallback stores. Once exceeded,
     * {@link cn.heartisland.common.redis.ratelimit.LocalTokenBucketRateLimiter} refuses new
     * keys with {@code FALLBACK_UNAVAILABLE}. Bounds the Java heap footprint of an outage.
     */
    private long localRateLimitMaxEntries = 200_000L;

    /**
     * Maximum number of distinct lock keys the local fallback stores.
     */
    private long localLockMaxEntries = 10_000L;

    /**
     * How many consecutive Redis failures before the fallback wrapper stops hitting Redis
     * for {@link #fallbackCoolDown}. Prevents hammering a partially-recovered Redis.
     */
    private int failThreshold = 3;

    /**
     * Skipped-Redis cool-down window once the failure threshold is hit.
     */
    private Duration fallbackCoolDown = Duration.ofSeconds(10);

    public boolean isFallbackEnabled() { return fallbackEnabled; }
    public void setFallbackEnabled(boolean fallbackEnabled) { this.fallbackEnabled = fallbackEnabled; }
    public long getLocalRateLimitMaxEntries() { return localRateLimitMaxEntries; }
    public void setLocalRateLimitMaxEntries(long n) { this.localRateLimitMaxEntries = n; }
    public long getLocalLockMaxEntries() { return localLockMaxEntries; }
    public void setLocalLockMaxEntries(long n) { this.localLockMaxEntries = n; }
    public int getFailThreshold() { return failThreshold; }
    public void setFailThreshold(int failThreshold) { this.failThreshold = failThreshold; }
    public Duration getFallbackCoolDown() { return fallbackCoolDown; }
    public void setFallbackCoolDown(Duration fallbackCoolDown) { this.fallbackCoolDown = fallbackCoolDown; }
}