CREATE TABLE appointment (
    id BIGINT NOT NULL,
    slot_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    counselor_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    request_note VARCHAR(1000) NULL,
    decision_note VARCHAR(1000) NULL,
    idempotency_key VARCHAR(100) NOT NULL,
    active_slot_id BIGINT GENERATED ALWAYS AS (
        CASE WHEN status IN ('PENDING', 'ACCEPTED', 'IN_PROGRESS') THEN slot_id ELSE NULL END
    ) STORED,
    accepted_at TIMESTAMP(6) NULL,
    cancelled_at TIMESTAMP(6) NULL,
    started_at TIMESTAMP(6) NULL,
    completed_at TIMESTAMP(6) NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    created_trace_id CHAR(32) NOT NULL,
    updated_trace_id CHAR(32) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_appointment_active_slot (active_slot_id),
    UNIQUE KEY uk_appointment_idempotency (user_id, idempotency_key),
    CONSTRAINT fk_appointment_slot FOREIGN KEY (slot_id) REFERENCES counselor_slot (id),
    CONSTRAINT chk_appointment_status CHECK (status IN ('PENDING','ACCEPTED','REJECTED','CANCELLED','IN_PROGRESS','COMPLETED')),
    INDEX idx_appointment_user (user_id, created_at DESC, id DESC),
    INDEX idx_appointment_counselor (counselor_id, status, created_at DESC, id DESC),
    INDEX idx_appointment_slot (slot_id, status)
) ENGINE=InnoDB;
