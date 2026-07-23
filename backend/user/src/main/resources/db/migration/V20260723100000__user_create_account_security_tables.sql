CREATE TABLE app_user (
    id BIGINT NOT NULL,
    email VARCHAR(254) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    nickname VARCHAR(50) NOT NULL,
    avatar_file_id BIGINT NULL,
    bio VARCHAR(500) NULL,
    status VARCHAR(20) NOT NULL,
    token_version BIGINT NOT NULL DEFAULT 1,
    must_change_password TINYINT(1) NOT NULL DEFAULT 0,
    last_login_at TIMESTAMP(6) NULL,
    created_by BIGINT NULL,
    updated_by BIGINT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    created_trace_id CHAR(32) NOT NULL,
    updated_trace_id CHAR(32) NOT NULL,
    deleted TINYINT(1) NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_app_user_email UNIQUE (email),
    CONSTRAINT chk_app_user_status CHECK (status IN ('ACTIVE', 'BANNED', 'DISABLED')),
    CONSTRAINT chk_app_user_token_version CHECK (token_version > 0),
    INDEX idx_app_user_status_created_at (status, created_at)
) ENGINE=InnoDB;

CREATE TABLE role (
    id BIGINT NOT NULL,
    code VARCHAR(40) NOT NULL,
    name VARCHAR(60) NOT NULL,
    is_system TINYINT(1) NOT NULL DEFAULT 1,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_role_code UNIQUE (code)
) ENGINE=InnoDB;

CREATE TABLE permission (
    id BIGINT NOT NULL,
    code VARCHAR(80) NOT NULL,
    name VARCHAR(80) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_permission_code UNIQUE (code)
) ENGINE=InnoDB;

CREATE TABLE role_permission (
    role_id BIGINT NOT NULL,
    permission_id BIGINT NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (role_id, permission_id),
    CONSTRAINT fk_role_permission_role FOREIGN KEY (role_id) REFERENCES role (id),
    CONSTRAINT fk_role_permission_permission FOREIGN KEY (permission_id) REFERENCES permission (id)
) ENGINE=InnoDB;

CREATE TABLE user_role (
    id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    role_id BIGINT NOT NULL,
    granted_by BIGINT NULL,
    granted_at TIMESTAMP(6) NOT NULL,
    revoked_by BIGINT NULL,
    revoked_at TIMESTAMP(6) NULL,
    active_role_id BIGINT GENERATED ALWAYS AS (CASE WHEN revoked_at IS NULL THEN role_id ELSE NULL END) STORED,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_user_role_active UNIQUE (user_id, active_role_id),
    CONSTRAINT fk_user_role_user FOREIGN KEY (user_id) REFERENCES app_user (id),
    CONSTRAINT fk_user_role_role FOREIGN KEY (role_id) REFERENCES role (id),
    INDEX idx_user_role_active_user (user_id, revoked_at)
) ENGINE=InnoDB;

CREATE TABLE refresh_session (
    id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    token_hash CHAR(64) NOT NULL,
    family_id CHAR(36) NOT NULL,
    device_id VARCHAR(64) NOT NULL,
    expires_at TIMESTAMP(6) NOT NULL,
    revoked_at TIMESTAMP(6) NULL,
    replaced_by_id BIGINT NULL,
    ip_hash CHAR(64) NULL,
    user_agent_hash CHAR(64) NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_refresh_session_token_hash UNIQUE (token_hash),
    CONSTRAINT fk_refresh_session_user FOREIGN KEY (user_id) REFERENCES app_user (id),
    CONSTRAINT fk_refresh_session_replaced_by FOREIGN KEY (replaced_by_id) REFERENCES refresh_session (id),
    INDEX idx_refresh_session_family (family_id, revoked_at),
    INDEX idx_refresh_session_user_expires_at (user_id, expires_at)
) ENGINE=InnoDB;

CREATE TABLE temporary_password_reset (
    id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    password_version BIGINT NOT NULL,
    reset_by BIGINT NULL,
    reason VARCHAR(500) NOT NULL,
    used_at TIMESTAMP(6) NULL,
    expires_at TIMESTAMP(6) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_temporary_password_reset_user FOREIGN KEY (user_id) REFERENCES app_user (id),
    INDEX idx_temporary_password_reset_user_expires_at (user_id, expires_at)
) ENGINE=InnoDB;

INSERT INTO role (id, code, name, is_system, created_at) VALUES
    (1, 'USER', '普通用户', 1, UTC_TIMESTAMP(6)),
    (2, 'VOLUNTEER', '志愿者', 1, UTC_TIMESTAMP(6)),
    (3, 'COUNSELOR', '咨询师', 1, UTC_TIMESTAMP(6)),
    (4, 'ADMIN', '管理员', 1, UTC_TIMESTAMP(6)),
    (5, 'SUPER_ADMIN', '超级管理员', 1, UTC_TIMESTAMP(6));
