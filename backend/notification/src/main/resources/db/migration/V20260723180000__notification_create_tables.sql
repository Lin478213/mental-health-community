CREATE TABLE event_consumption (
    consumer_name VARCHAR(100) NOT NULL,
    event_id CHAR(36) NOT NULL,
    consumed_at TIMESTAMP(6) NOT NULL,
    trace_id CHAR(32) NOT NULL,
    PRIMARY KEY (consumer_name, event_id)
) ENGINE=InnoDB;

CREATE TABLE notification (
    id BIGINT NOT NULL,
    recipient_id BIGINT NOT NULL,
    type VARCHAR(50) NOT NULL,
    actor_id BIGINT NULL,
    resource_type VARCHAR(64) NULL,
    resource_id VARCHAR(64) NULL,
    target_ref_id CHAR(36) NULL,
    title VARCHAR(120) NOT NULL,
    content VARCHAR(500) NOT NULL,
    event_id CHAR(36) NOT NULL,
    read_at TIMESTAMP(6) NULL,
    created_at TIMESTAMP(6) NOT NULL,
    created_trace_id CHAR(32) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_notification_event_type (recipient_id, event_id, type),
    KEY idx_notification_inbox (recipient_id, read_at, created_at DESC, id DESC),
    CONSTRAINT chk_notification_targets CHECK (resource_id IS NULL OR target_ref_id IS NULL)
) ENGINE=InnoDB;
