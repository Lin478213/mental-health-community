CREATE TABLE counselor_application (
    id BIGINT NOT NULL,
    applicant_id BIGINT NOT NULL,
    real_name_ciphertext VARBINARY(4096) NOT NULL,
    key_version VARCHAR(40) NOT NULL,
    introduction VARCHAR(2000) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    active_applicant_id BIGINT GENERATED ALWAYS AS (
        CASE WHEN status IN ('PENDING', 'NEEDS_INFO') THEN applicant_id ELSE NULL END
    ) STORED,
    reviewer_id BIGINT NULL,
    review_note VARCHAR(1000) NULL,
    reviewed_at TIMESTAMP(6) NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    created_trace_id CHAR(32) NOT NULL,
    updated_trace_id CHAR(32) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_counselor_application_active_applicant (active_applicant_id),
    CONSTRAINT chk_counselor_application_status CHECK (status IN ('PENDING','NEEDS_INFO','APPROVED','REJECTED')),
    INDEX idx_counselor_application_status (status, created_at),
    INDEX idx_counselor_application_applicant (applicant_id, created_at)
) ENGINE=InnoDB;

CREATE TABLE counselor_credential (
    application_id BIGINT NOT NULL,
    file_id BIGINT NOT NULL,
    credential_type VARCHAR(40) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (application_id, file_id),
    CONSTRAINT fk_counselor_credential_application FOREIGN KEY (application_id) REFERENCES counselor_application (id)
) ENGINE=InnoDB;

CREATE TABLE counselor_profile (
    user_id BIGINT NOT NULL,
    display_name VARCHAR(100) NOT NULL,
    introduction VARCHAR(2000) NOT NULL,
    verification_status VARCHAR(20) NOT NULL,
    rating_avg DECIMAL(3,2) NOT NULL DEFAULT 0.00,
    rating_count INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (user_id),
    CONSTRAINT chk_counselor_profile_status CHECK (verification_status IN ('PENDING','APPROVED','REJECTED')),
    INDEX idx_counselor_profile_status (verification_status, user_id)
) ENGINE=InnoDB;

CREATE TABLE expertise (
    id BIGINT NOT NULL,
    code VARCHAR(40) NOT NULL,
    name VARCHAR(100) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_expertise_code (code)
) ENGINE=InnoDB;

CREATE TABLE counselor_application_expertise (
    application_id BIGINT NOT NULL,
    expertise_id BIGINT NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (application_id, expertise_id),
    CONSTRAINT fk_application_expertise_application FOREIGN KEY (application_id) REFERENCES counselor_application (id),
    CONSTRAINT fk_application_expertise_expertise FOREIGN KEY (expertise_id) REFERENCES expertise (id)
) ENGINE=InnoDB;

INSERT INTO expertise (id, code, name, enabled, created_at) VALUES
    (1, 'ANXIETY', '情绪与焦虑', TRUE, UTC_TIMESTAMP(6)),
    (2, 'RELATIONSHIPS', '关系与沟通', TRUE, UTC_TIMESTAMP(6)),
    (3, 'GRIEF', '哀伤与失落', TRUE, UTC_TIMESTAMP(6)),
    (4, 'GROWTH', '成长与适应', TRUE, UTC_TIMESTAMP(6));

CREATE TABLE counselor_expertise (
    counselor_id BIGINT NOT NULL,
    expertise_id BIGINT NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (counselor_id, expertise_id),
    CONSTRAINT fk_counselor_expertise_expertise FOREIGN KEY (expertise_id) REFERENCES expertise (id)
) ENGINE=InnoDB;

CREATE TABLE counselor_schedule_rule (
    id BIGINT NOT NULL,
    counselor_id BIGINT NOT NULL,
    weekday TINYINT NOT NULL,
    start_time TIME NOT NULL,
    end_time TIME NOT NULL,
    timezone VARCHAR(40) NOT NULL DEFAULT 'Asia/Shanghai',
    effective_from DATE NOT NULL,
    effective_to DATE NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT chk_schedule_rule_weekday CHECK (weekday BETWEEN 1 AND 7),
    CONSTRAINT chk_schedule_rule_time CHECK (start_time < end_time),
    INDEX idx_schedule_rule_counselor (counselor_id, enabled, effective_from)
) ENGINE=InnoDB;

CREATE TABLE counselor_schedule_override (
    id BIGINT NOT NULL,
    counselor_id BIGINT NOT NULL,
    slot_date DATE NOT NULL,
    start_time TIME NOT NULL,
    end_time TIME NOT NULL,
    action VARCHAR(10) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT chk_schedule_override_action CHECK (action IN ('ADD','CLOSE','REPLACE')),
    CONSTRAINT chk_schedule_override_time CHECK (start_time < end_time),
    UNIQUE KEY uk_schedule_override_range (counselor_id, slot_date, start_time, end_time, action),
    INDEX idx_schedule_override_date (counselor_id, slot_date)
) ENGINE=InnoDB;

CREATE TABLE counselor_slot (
    id BIGINT NOT NULL,
    counselor_id BIGINT NOT NULL,
    slot_date DATE NOT NULL,
    start_time TIME NOT NULL,
    end_time TIME NOT NULL,
    start_at_utc TIMESTAMP(6) NOT NULL,
    end_at_utc TIMESTAMP(6) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'AVAILABLE',
    source_type VARCHAR(20) NOT NULL,
    active_appointment_id BIGINT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT chk_counselor_slot_status CHECK (status IN ('AVAILABLE','LOCKED','COMPLETED','CLOSED')),
    UNIQUE KEY uk_counselor_slot_time (counselor_id, slot_date, start_time),
    INDEX idx_counselor_slot_public (counselor_id, status, start_at_utc),
    INDEX idx_counselor_slot_active_appointment (active_appointment_id)
) ENGINE=InnoDB;
