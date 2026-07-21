package cn.heartisland.common.persistence.outbox;

/**
 * Stable status codes for {@code outbox_event}. Stored as uppercase strings in MySQL.
 * The codes match {@code docs/database.md} section 12.1 and {@code docs/plan.md} section 5.8.
 */
public enum OutboxEventStatus {
    PENDING,
    PROCESSING,
    PUBLISHED,
    FAILED;

    public String code() {
        return name();
    }
}