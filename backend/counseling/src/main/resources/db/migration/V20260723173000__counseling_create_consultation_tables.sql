CREATE TABLE consultation_session (
    id BIGINT NOT NULL,
    appointment_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    wrapped_data_key LONGBLOB NOT NULL,
    key_version VARCHAR(40) NOT NULL,
    next_seq BIGINT NOT NULL DEFAULT 1,
    started_at TIMESTAMP(6) NOT NULL,
    ended_at TIMESTAMP(6) NULL,
    ended_by BIGINT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    created_trace_id CHAR(32) NOT NULL,
    updated_trace_id CHAR(32) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_consultation_session_appointment (appointment_id),
    CONSTRAINT chk_consultation_session_status CHECK (status IN ('READY','ACTIVE','COMPLETED')),
    INDEX idx_consultation_session_status (status, updated_at)
) ENGINE=InnoDB;

CREATE TABLE consultation_message (
    id BIGINT NOT NULL,
    session_id BIGINT NOT NULL,
    sender_id BIGINT NOT NULL,
    client_message_id CHAR(36) NOT NULL,
    seq BIGINT NOT NULL,
    ciphertext LONGBLOB NOT NULL,
    nonce BINARY(12) NOT NULL,
    sent_at TIMESTAMP(6) NOT NULL,
    created_trace_id CHAR(32) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_consultation_message_client (session_id, sender_id, client_message_id),
    UNIQUE KEY uk_consultation_message_seq (session_id, seq),
    CONSTRAINT fk_consultation_message_session FOREIGN KEY (session_id) REFERENCES consultation_session (id),
    INDEX idx_consultation_message_history (session_id, seq DESC)
) ENGINE=InnoDB;

CREATE TABLE consultation_record (
    session_id BIGINT NOT NULL,
    summary_ciphertext LONGBLOB NOT NULL,
    nonce BINARY(12) NOT NULL,
    key_version VARCHAR(40) NOT NULL,
    generated_at TIMESTAMP(6) NOT NULL,
    created_trace_id CHAR(32) NOT NULL,
    PRIMARY KEY (session_id),
    CONSTRAINT fk_consultation_record_session FOREIGN KEY (session_id) REFERENCES consultation_session (id)
) ENGINE=InnoDB;

CREATE TABLE consultation_review (
    id BIGINT NOT NULL,
    appointment_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    counselor_id BIGINT NOT NULL,
    rating TINYINT NOT NULL,
    content VARCHAR(2000) NULL,
    reply VARCHAR(2000) NULL,
    replied_at TIMESTAMP(6) NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_consultation_review_appointment (appointment_id),
    CONSTRAINT chk_consultation_review_rating CHECK (rating BETWEEN 1 AND 5),
    INDEX idx_consultation_review_counselor (counselor_id, created_at DESC)
) ENGINE=InnoDB;
