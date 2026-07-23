CREATE TABLE detection_rule (
    id BIGINT NOT NULL, rule_type VARCHAR(30) NOT NULL, pattern VARCHAR(500) NOT NULL,
    risk_level VARCHAR(20) NOT NULL, action VARCHAR(20) NOT NULL, enabled TINYINT(1) NOT NULL DEFAULT 1,
    priority INT NOT NULL DEFAULT 100, created_at TIMESTAMP(6) NOT NULL, updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id), UNIQUE KEY uk_detection_rule (rule_type, pattern),
    CONSTRAINT chk_detection_rule_risk CHECK (risk_level IN ('LOW','MEDIUM','HIGH','CRISIS')),
    CONSTRAINT chk_detection_rule_action CHECK (action IN ('REVIEW','ISOLATE','CRISIS')),
    INDEX idx_detection_rule_enabled (enabled, rule_type, priority)
) ENGINE=InnoDB;

CREATE TABLE detection_hit (
    id BIGINT NOT NULL, rule_id BIGINT NOT NULL, resource_type VARCHAR(30) NOT NULL,
    resource_id BIGINT NOT NULL, matched_fragment_hash CHAR(64) NOT NULL, risk_level VARCHAR(20) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL, trace_id CHAR(32) NOT NULL, PRIMARY KEY (id),
    CONSTRAINT fk_detection_hit_rule FOREIGN KEY (rule_id) REFERENCES detection_rule (id),
    INDEX idx_detection_hit_resource (resource_type, resource_id)
) ENGINE=InnoDB;

CREATE TABLE moderation_case (
    id BIGINT NOT NULL, resource_type VARCHAR(30) NOT NULL, resource_id BIGINT NOT NULL,
    source VARCHAR(20) NOT NULL, risk_level VARCHAR(20) NOT NULL, status VARCHAR(20) NOT NULL,
    assigned_to BIGINT NULL, resolved_at TIMESTAMP(6) NULL, created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL, PRIMARY KEY (id),
    CONSTRAINT fk_moderation_case_assignee FOREIGN KEY (assigned_to) REFERENCES app_user (id),
    CONSTRAINT chk_moderation_case_status CHECK (status IN ('PENDING','IN_REVIEW','RESOLVED','ESCALATED','CLOSED')),
    INDEX idx_moderation_case_queue (status, risk_level, created_at),
    INDEX idx_moderation_case_resource (resource_type, resource_id)
) ENGINE=InnoDB;

CREATE TABLE moderation_action (
    id BIGINT NOT NULL, case_id BIGINT NOT NULL, actor_id BIGINT NOT NULL, action VARCHAR(30) NOT NULL,
    reason VARCHAR(1000) NOT NULL, result VARCHAR(20) NOT NULL, created_at TIMESTAMP(6) NOT NULL,
    trace_id CHAR(32) NOT NULL, PRIMARY KEY (id),
    CONSTRAINT fk_moderation_action_case FOREIGN KEY (case_id) REFERENCES moderation_case (id),
    CONSTRAINT fk_moderation_action_actor FOREIGN KEY (actor_id) REFERENCES app_user (id),
    INDEX idx_moderation_action_case (case_id, created_at, id)
) ENGINE=InnoDB;

CREATE TABLE report (
    id BIGINT NOT NULL, reporter_id BIGINT NOT NULL, target_type VARCHAR(30) NOT NULL, target_id BIGINT NOT NULL,
    reason_code VARCHAR(30) NOT NULL, description VARCHAR(1000) NULL, context_json JSON NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING', resolved_by BIGINT NULL, resolved_at TIMESTAMP(6) NULL,
    resolution VARCHAR(1000) NULL, created_at TIMESTAMP(6) NOT NULL, updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id), CONSTRAINT fk_report_reporter FOREIGN KEY (reporter_id) REFERENCES app_user (id),
    CONSTRAINT fk_report_resolver FOREIGN KEY (resolved_by) REFERENCES app_user (id),
    CONSTRAINT chk_report_status CHECK (status IN ('PENDING','PROCESSING','RESOLVED','DISMISSED')),
    UNIQUE KEY uk_report_repeat (reporter_id, target_type, target_id, reason_code, status),
    INDEX idx_report_queue (status, created_at), INDEX idx_report_target (target_type, target_id)
) ENGINE=InnoDB;

CREATE TABLE user_sanction (
    id BIGINT NOT NULL, user_id BIGINT NOT NULL, type VARCHAR(10) NOT NULL, starts_at TIMESTAMP(6) NOT NULL,
    ends_at TIMESTAMP(6) NULL, reason VARCHAR(1000) NOT NULL, status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    issued_by BIGINT NOT NULL, revoked_by BIGINT NULL, revoked_at TIMESTAMP(6) NULL, created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id), CONSTRAINT fk_sanction_user FOREIGN KEY (user_id) REFERENCES app_user (id),
    CONSTRAINT fk_sanction_issuer FOREIGN KEY (issued_by) REFERENCES app_user (id),
    CONSTRAINT fk_sanction_revoker FOREIGN KEY (revoked_by) REFERENCES app_user (id),
    CONSTRAINT chk_sanction_type CHECK (type IN ('MUTE','BAN')),
    CONSTRAINT chk_sanction_status CHECK (status IN ('ACTIVE','EXPIRED','REVOKED')),
    INDEX idx_sanction_user (user_id, status, ends_at)
) ENGINE=InnoDB;

CREATE TABLE crisis_event (
    id BIGINT NOT NULL, source_type VARCHAR(30) NOT NULL, source_id BIGINT NOT NULL, risk_level VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'OPEN', summary VARCHAR(1000) NOT NULL, owner_admin_id BIGINT NULL,
    resolved_at TIMESTAMP(6) NULL, created_at TIMESTAMP(6) NOT NULL, updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id), CONSTRAINT fk_crisis_owner FOREIGN KEY (owner_admin_id) REFERENCES app_user (id),
    CONSTRAINT chk_crisis_status CHECK (status IN ('OPEN','ASSESSING','ESCALATED','RESOLVED','CLOSED')),
    INDEX idx_crisis_queue (status, risk_level, created_at)
) ENGINE=InnoDB;

CREATE TABLE crisis_event_note (
    id BIGINT NOT NULL, crisis_event_id BIGINT NOT NULL, author_id BIGINT NOT NULL, author_role VARCHAR(30) NOT NULL,
    content VARCHAR(2000) NOT NULL, created_at TIMESTAMP(6) NOT NULL, trace_id CHAR(32) NOT NULL,
    PRIMARY KEY (id), CONSTRAINT fk_crisis_note_event FOREIGN KEY (crisis_event_id) REFERENCES crisis_event (id),
    CONSTRAINT fk_crisis_note_author FOREIGN KEY (author_id) REFERENCES app_user (id),
    INDEX idx_crisis_note_event (crisis_event_id, created_at, id)
) ENGINE=InnoDB;

INSERT INTO detection_rule (id, rule_type, pattern, risk_level, action, enabled, priority, created_at, updated_at) VALUES
    (1, 'CRISIS_KEYWORD', '自杀', 'CRISIS', 'CRISIS', 1, 1, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
    (2, 'CRISIS_KEYWORD', '伤害自己', 'CRISIS', 'CRISIS', 1, 2, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));
