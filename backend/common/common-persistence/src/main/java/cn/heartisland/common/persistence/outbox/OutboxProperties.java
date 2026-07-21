package cn.heartisland.common.persistence.outbox;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Configuration for the transactional outbox dispatcher and cleanup service. Defaults reflect
 * {@code docs/plan.md} section 6.12: 2 minute lease, 5 max attempts, 7 day published retention.
 * The permanently-failed retention (30 days + human confirmation) lives here but is exposed
 * through {@code failedRetention} only so the cleanup task can export summaries; the actual
 * DELETE must be triggered by an explicit admin operation in A-01.
 *
 * <p>Property validation is enforced in {@code common-web} via {@code spring-boot-starter-validation}
 * once C-04 lands. This class intentionally avoids bean-validation annotations so that
 * {@code common-persistence} stays free of the web starter dependency.
 */
@ConfigurationProperties(prefix = "heart-island.outbox")
public class OutboxProperties {

    /**
     * How long a PROCESSING row may stay locked before lease recovery considers it failed.
     */
    private Duration lease = Duration.ofMinutes(2);

    /**
     * Maximum number of attempts before a failed event becomes permanently FAILED.
     */
    private int maxAttempts = 5;

    /**
     * Backoff applied when scheduling the next attempt after a recoverable failure.
     */
    private Duration retryBackoff = Duration.ofSeconds(30);

    /**
     * Maximum number of events a dispatcher claim pulls in one pass.
     */
    private int claimBatchSize = 20;

    /**
     * Time a PUBLISHED event is retained before being physically deleted.
     */
    private Duration publishedRetention = Duration.ofDays(7);

    /**
     * Time a FAILED event is retained before its summary must be exported and deleted
     * through the admin interface; this only controls the export threshold, not deletion.
     */
    private Duration failedRetention = Duration.ofDays(30);

    public Duration getLease() { return lease; }
    public void setLease(Duration lease) { this.lease = lease; }
    public int getMaxAttempts() { return maxAttempts; }
    public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }
    public Duration getRetryBackoff() { return retryBackoff; }
    public void setRetryBackoff(Duration retryBackoff) { this.retryBackoff = retryBackoff; }
    public int getClaimBatchSize() { return claimBatchSize; }
    public void setClaimBatchSize(int claimBatchSize) { this.claimBatchSize = claimBatchSize; }
    public Duration getPublishedRetention() { return publishedRetention; }
    public void setPublishedRetention(Duration publishedRetention) { this.publishedRetention = publishedRetention; }
    public Duration getFailedRetention() { return failedRetention; }
    public void setFailedRetention(Duration failedRetention) { this.failedRetention = failedRetention; }
}