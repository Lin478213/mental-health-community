CREATE TABLE volunteer_application (
    id BIGINT NOT NULL,
    applicant_id BIGINT NOT NULL,
    statement TEXT NOT NULL,
    status VARCHAR(20) NOT NULL,
    reviewer_id BIGINT NULL,
    review_note VARCHAR(1000) NULL,
    reviewed_at TIMESTAMP(6) NULL,
    active_applicant_id BIGINT GENERATED ALWAYS AS (
        CASE WHEN status IN ('PENDING', 'NEEDS_INFO') THEN applicant_id ELSE NULL END
    ) STORED,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_volunteer_application_applicant FOREIGN KEY (applicant_id) REFERENCES app_user (id),
    CONSTRAINT fk_volunteer_application_reviewer FOREIGN KEY (reviewer_id) REFERENCES app_user (id),
    CONSTRAINT chk_volunteer_application_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'NEEDS_INFO')),
    CONSTRAINT uk_volunteer_application_active_applicant UNIQUE (active_applicant_id),
    INDEX idx_volunteer_application_status_created (status, created_at),
    INDEX idx_volunteer_application_applicant_created (applicant_id, created_at)
) ENGINE=InnoDB;
