package cn.heartisland.common.scheduling.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "heart-island.scheduling")
public class CommonSchedulingProperties {
    private Duration defaultLockTtl = Duration.ofMinutes(5);
    private int defaultMaxAttempts = 3;
    private Duration retryBackoff = Duration.ofSeconds(30);
    private String lockPrefix = "heart-island:scheduling";
    private Outbox outbox = new Outbox();

    public Duration getDefaultLockTtl() {
        return defaultLockTtl;
    }

    public void setDefaultLockTtl(Duration defaultLockTtl) {
        this.defaultLockTtl = defaultLockTtl;
    }

    public int getDefaultMaxAttempts() {
        return defaultMaxAttempts;
    }

    public void setDefaultMaxAttempts(int defaultMaxAttempts) {
        this.defaultMaxAttempts = defaultMaxAttempts;
    }

    public Duration getRetryBackoff() {
        return retryBackoff;
    }

    public void setRetryBackoff(Duration retryBackoff) {
        this.retryBackoff = retryBackoff;
    }

    public String getLockPrefix() {
        return lockPrefix;
    }

    public void setLockPrefix(String lockPrefix) {
        this.lockPrefix = lockPrefix;
    }

    public Outbox getOutbox() {
        return outbox;
    }

    public void setOutbox(Outbox outbox) {
        this.outbox = outbox;
    }

    public static class Outbox {
        private boolean enabled = true;
        private String taskId = "outbox.dispatch";
        private String cleanupTaskId = "outbox.cleanup-published";
        private Duration publishedRetention = Duration.ofDays(7);

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getTaskId() {
            return taskId;
        }

        public void setTaskId(String taskId) {
            this.taskId = taskId;
        }

        public String getCleanupTaskId() {
            return cleanupTaskId;
        }

        public void setCleanupTaskId(String cleanupTaskId) {
            this.cleanupTaskId = cleanupTaskId;
        }

        public Duration getPublishedRetention() {
            return publishedRetention;
        }

        public void setPublishedRetention(Duration publishedRetention) {
            this.publishedRetention = publishedRetention;
        }
    }
}
