CREATE TABLE direct_message_request (
    id BIGINT NOT NULL, sender_id BIGINT NOT NULL, recipient_id BIGINT NOT NULL, pair_key BINARY(32) NOT NULL,
    active_pair_key BINARY(32) GENERATED ALWAYS AS (CASE WHEN status = 'PENDING' THEN pair_key ELSE NULL END) STORED,
    greeting VARCHAR(1000) NOT NULL, status VARCHAR(20) NOT NULL DEFAULT 'PENDING', responded_at TIMESTAMP(6) NULL,
    cancelled_at TIMESTAMP(6) NULL, created_at TIMESTAMP(6) NOT NULL, updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id), CONSTRAINT fk_dm_request_sender FOREIGN KEY (sender_id) REFERENCES app_user (id),
    CONSTRAINT fk_dm_request_recipient FOREIGN KEY (recipient_id) REFERENCES app_user (id),
    CONSTRAINT chk_dm_request_users CHECK (sender_id <> recipient_id),
    CONSTRAINT chk_dm_request_status CHECK (status IN ('PENDING','ACCEPTED','REJECTED','CANCELLED')),
    UNIQUE KEY uk_dm_request_active_pair (active_pair_key), INDEX idx_dm_request_recipient (recipient_id, status, created_at)
) ENGINE=InnoDB;

CREATE TABLE direct_conversation (
    id BIGINT NOT NULL, pair_key BINARY(32) NOT NULL, status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    last_message_id BIGINT NULL, last_message_at TIMESTAMP(6) NULL, next_seq BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMP(6) NOT NULL, updated_at TIMESTAMP(6) NOT NULL, PRIMARY KEY (id),
    UNIQUE KEY uk_dm_conversation_pair (pair_key), CONSTRAINT chk_dm_conversation_status CHECK (status IN ('ACTIVE','CLOSED'))
) ENGINE=InnoDB;

CREATE TABLE direct_conversation_participant (
    conversation_id BIGINT NOT NULL, user_id BIGINT NOT NULL, joined_at TIMESTAMP(6) NOT NULL,
    last_read_seq BIGINT NOT NULL DEFAULT 0, left_at TIMESTAMP(6) NULL, PRIMARY KEY (conversation_id, user_id),
    CONSTRAINT fk_dm_participant_conversation FOREIGN KEY (conversation_id) REFERENCES direct_conversation (id),
    CONSTRAINT fk_dm_participant_user FOREIGN KEY (user_id) REFERENCES app_user (id)
) ENGINE=InnoDB;

CREATE TABLE direct_message (
    id BIGINT NOT NULL, conversation_id BIGINT NOT NULL, sender_id BIGINT NOT NULL,
    client_message_id CHAR(36) NOT NULL, seq BIGINT NOT NULL, body TEXT NOT NULL, sent_at TIMESTAMP(6) NOT NULL,
    created_trace_id CHAR(32) NOT NULL, PRIMARY KEY (id),
    CONSTRAINT fk_dm_message_conversation FOREIGN KEY (conversation_id) REFERENCES direct_conversation (id),
    CONSTRAINT fk_dm_message_sender FOREIGN KEY (sender_id) REFERENCES app_user (id),
    UNIQUE KEY uk_dm_message_client (conversation_id, sender_id, client_message_id),
    UNIQUE KEY uk_dm_message_seq (conversation_id, seq), INDEX idx_dm_message_history (conversation_id, seq DESC)
) ENGINE=InnoDB;

CREATE TABLE user_block (
    blocker_id BIGINT NOT NULL, blocked_id BIGINT NOT NULL, created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (blocker_id, blocked_id), CONSTRAINT chk_user_block_self CHECK (blocker_id <> blocked_id),
    CONSTRAINT fk_user_block_blocker FOREIGN KEY (blocker_id) REFERENCES app_user (id),
    CONSTRAINT fk_user_block_blocked FOREIGN KEY (blocked_id) REFERENCES app_user (id)
) ENGINE=InnoDB;

CREATE TABLE message_report (
    id BIGINT NOT NULL, message_id BIGINT NOT NULL, reporter_id BIGINT NOT NULL, reason_code VARCHAR(30) NOT NULL,
    description VARCHAR(1000) NULL, status VARCHAR(20) NOT NULL DEFAULT 'PENDING', created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id), CONSTRAINT fk_message_report_message FOREIGN KEY (message_id) REFERENCES direct_message (id),
    CONSTRAINT fk_message_report_reporter FOREIGN KEY (reporter_id) REFERENCES app_user (id),
    CONSTRAINT chk_message_report_status CHECK (status IN ('PENDING','RESOLVED','DISMISSED')),
    UNIQUE KEY uk_message_report_repeat (message_id, reporter_id, reason_code)
) ENGINE=InnoDB;
