CREATE TABLE stored_file (
    id BIGINT NOT NULL AUTO_INCREMENT,
    owner_id BIGINT NOT NULL,
    purpose VARCHAR(30) NOT NULL,
    storage_key VARCHAR(255) NOT NULL,
    original_name VARCHAR(255) NOT NULL,
    mime_type VARCHAR(100) NOT NULL,
    size_bytes BIGINT NOT NULL,
    sha256 CHAR(64) NOT NULL,
    status VARCHAR(20) NOT NULL,
    is_encrypted BOOLEAN NOT NULL DEFAULT FALSE,
    key_version VARCHAR(32) NULL,
    content_aad VARCHAR(128) NULL,
    created_by BIGINT NULL,
    updated_by BIGINT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    created_trace_id CHAR(32) NOT NULL,
    updated_trace_id CHAR(32) NOT NULL,
    deleted BOOLEAN NOT NULL DEFAULT FALSE,
    version BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_stored_file_storage_key (storage_key),
    KEY idx_stored_file_owner_purpose_status (owner_id, purpose, status),
    KEY idx_stored_file_status_created (status, created_at),
    CONSTRAINT chk_stored_file_size CHECK (size_bytes > 0),
    CONSTRAINT chk_stored_file_status CHECK (status IN ('PENDING','ACTIVE','QUARANTINED','DELETED')),
    CONSTRAINT chk_stored_file_purpose CHECK (purpose IN ('AVATAR','POST_IMAGE','COUNSELOR_CREDENTIAL')),
    CONSTRAINT chk_stored_file_encryption CHECK (
        (is_encrypted = 0 AND key_version IS NULL AND content_aad IS NULL)
        OR (is_encrypted = 1 AND key_version IS NOT NULL AND content_aad IS NOT NULL)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
