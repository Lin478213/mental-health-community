CREATE TABLE identity_unlock_request (
    id BIGINT NOT NULL, crisis_event_id BIGINT NOT NULL, requester_id BIGINT NOT NULL,
    reason VARCHAR(1000) NOT NULL, status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    reviewer_id BIGINT NULL, review_note VARCHAR(1000) NULL, reviewed_at TIMESTAMP(6) NULL,
    expires_at TIMESTAMP(6) NULL, created_at TIMESTAMP(6) NOT NULL, updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id), CONSTRAINT fk_unlock_request_crisis FOREIGN KEY (crisis_event_id) REFERENCES crisis_event (id),
    CONSTRAINT fk_unlock_request_requester FOREIGN KEY (requester_id) REFERENCES app_user (id),
    CONSTRAINT fk_unlock_request_reviewer FOREIGN KEY (reviewer_id) REFERENCES app_user (id),
    CONSTRAINT chk_unlock_request_status CHECK (status IN ('PENDING','APPROVED','REJECTED','EXPIRED','CONSUMED')),
    INDEX idx_unlock_request_requester (requester_id, created_at), INDEX idx_unlock_request_status (status, created_at)
) ENGINE=InnoDB;

CREATE TABLE identity_unlock_grant (
    id BIGINT NOT NULL, request_id BIGINT NOT NULL, grantee_id BIGINT NOT NULL,
    resource_type VARCHAR(30) NOT NULL, resource_id BIGINT NOT NULL, expires_at TIMESTAMP(6) NOT NULL,
    consumed_at TIMESTAMP(6) NULL, consumed_trace_id CHAR(32) NULL, PRIMARY KEY (id),
    CONSTRAINT uk_unlock_grant_request UNIQUE (request_id),
    CONSTRAINT fk_unlock_grant_request FOREIGN KEY (request_id) REFERENCES identity_unlock_request (id),
    CONSTRAINT fk_unlock_grant_grantee FOREIGN KEY (grantee_id) REFERENCES app_user (id),
    INDEX idx_unlock_grant_scope (resource_type, resource_id)
) ENGINE=InnoDB;

CREATE TABLE identity_unlock_view (
    id BIGINT NOT NULL, grant_id BIGINT NOT NULL, viewer_id BIGINT NOT NULL,
    resource_type VARCHAR(30) NOT NULL, resource_id BIGINT NOT NULL, viewed_at TIMESTAMP(6) NOT NULL,
    trace_id CHAR(32) NOT NULL, result VARCHAR(20) NOT NULL, PRIMARY KEY (id),
    CONSTRAINT fk_unlock_view_grant FOREIGN KEY (grant_id) REFERENCES identity_unlock_grant (id),
    CONSTRAINT fk_unlock_view_viewer FOREIGN KEY (viewer_id) REFERENCES app_user (id),
    INDEX idx_unlock_view_grant (grant_id, viewed_at, id)
) ENGINE=InnoDB;
