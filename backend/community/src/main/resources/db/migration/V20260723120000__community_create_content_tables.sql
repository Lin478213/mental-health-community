CREATE TABLE post (
    id BIGINT NOT NULL,
    author_id BIGINT NULL,
    content TEXT NOT NULL,
    visibility VARCHAR(20) NOT NULL,
    moderation_status VARCHAR(20) NOT NULL,
    is_anonymous TINYINT(1) NOT NULL DEFAULT 0,
    published_at TIMESTAMP(6) NULL,
    like_count INT UNSIGNED NOT NULL DEFAULT 0,
    comment_count INT UNSIGNED NOT NULL DEFAULT 0,
    favorite_count INT UNSIGNED NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    created_trace_id CHAR(32) NOT NULL,
    updated_trace_id CHAR(32) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_post_author FOREIGN KEY (author_id) REFERENCES app_user (id),
    CONSTRAINT chk_post_visibility CHECK (visibility IN ('PUBLIC', 'ISOLATED', 'DELETED')),
    CONSTRAINT chk_post_moderation CHECK (moderation_status IN ('PASSED', 'PENDING', 'REJECTED', 'CRISIS')),
    CONSTRAINT chk_post_anonymous_author CHECK ((is_anonymous = 1 AND author_id IS NULL) OR (is_anonymous = 0 AND author_id IS NOT NULL)),
    INDEX idx_post_public (visibility, published_at DESC, id DESC),
    INDEX idx_post_author (author_id, created_at DESC),
    INDEX idx_post_moderation (moderation_status, created_at)
) ENGINE=InnoDB;

CREATE TABLE anonymous_identity_link (
    id BIGINT NOT NULL,
    resource_type VARCHAR(30) NOT NULL,
    resource_id BIGINT NOT NULL,
    owner_lookup_token BINARY(32) NOT NULL,
    ciphertext VARBINARY(2048) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    created_trace_id CHAR(32) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_anonymous_identity_resource UNIQUE (resource_type, resource_id),
    INDEX idx_anonymous_identity_owner (owner_lookup_token, resource_type)
) ENGINE=InnoDB;

CREATE TABLE comment (
    id BIGINT NOT NULL,
    post_id BIGINT NOT NULL,
    author_id BIGINT NULL,
    content TEXT NOT NULL,
    is_anonymous TINYINT(1) NOT NULL DEFAULT 0,
    moderation_status VARCHAR(20) NOT NULL DEFAULT 'PASSED',
    visibility VARCHAR(20) NOT NULL DEFAULT 'PUBLIC',
    published_at TIMESTAMP(6) NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_comment_post FOREIGN KEY (post_id) REFERENCES post (id),
    CONSTRAINT fk_comment_author FOREIGN KEY (author_id) REFERENCES app_user (id),
    CONSTRAINT chk_comment_anonymous_author CHECK ((is_anonymous = 1 AND author_id IS NULL) OR (is_anonymous = 0 AND author_id IS NOT NULL)),
    INDEX idx_comment_post (post_id, visibility, created_at, id)
) ENGINE=InnoDB;

CREATE TABLE topic (
    id BIGINT NOT NULL,
    normalized_name VARCHAR(80) NOT NULL,
    display_name VARCHAR(80) NOT NULL,
    usage_count INT UNSIGNED NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id), CONSTRAINT uk_topic_normalized UNIQUE (normalized_name)
) ENGINE=InnoDB;

CREATE TABLE post_topic (
    post_id BIGINT NOT NULL, topic_id BIGINT NOT NULL, created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (post_id, topic_id), CONSTRAINT fk_post_topic_post FOREIGN KEY (post_id) REFERENCES post (id),
    CONSTRAINT fk_post_topic_topic FOREIGN KEY (topic_id) REFERENCES topic (id), INDEX idx_post_topic_topic (topic_id, post_id)
) ENGINE=InnoDB;

CREATE TABLE post_image (
    post_id BIGINT NOT NULL, file_id BIGINT NOT NULL, sort_order TINYINT UNSIGNED NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (post_id, file_id), UNIQUE KEY uk_post_image_file (file_id),
    CONSTRAINT fk_post_image_post FOREIGN KEY (post_id) REFERENCES post (id),
    CONSTRAINT fk_post_image_file FOREIGN KEY (file_id) REFERENCES stored_file (id),
    CONSTRAINT chk_post_image_sort CHECK (sort_order BETWEEN 0 AND 8),
    UNIQUE KEY uk_post_image_order (post_id, sort_order)
) ENGINE=InnoDB;

CREATE TABLE emotion (
    id BIGINT NOT NULL, code VARCHAR(30) NOT NULL, name VARCHAR(50) NOT NULL,
    enabled TINYINT(1) NOT NULL DEFAULT 1, created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id), UNIQUE KEY uk_emotion_code (code)
) ENGINE=InnoDB;

CREATE TABLE post_emotion (
    post_id BIGINT NOT NULL, emotion_id BIGINT NOT NULL, sort_order TINYINT UNSIGNED NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (post_id, emotion_id),
    CONSTRAINT fk_post_emotion_post FOREIGN KEY (post_id) REFERENCES post (id),
    CONSTRAINT fk_post_emotion_emotion FOREIGN KEY (emotion_id) REFERENCES emotion (id),
    CONSTRAINT chk_post_emotion_sort CHECK (sort_order BETWEEN 0 AND 2),
    UNIQUE KEY uk_post_emotion_order (post_id, sort_order)
) ENGINE=InnoDB;

INSERT INTO emotion (id, code, name, enabled, created_at) VALUES
    (1, 'LOW_MOOD', '低落', 1, UTC_TIMESTAMP(6)),
    (2, 'ANXIETY', '焦虑', 1, UTC_TIMESTAMP(6)),
    (3, 'LONELY', '孤独', 1, UTC_TIMESTAMP(6)),
    (4, 'ANGRY', '生气', 1, UTC_TIMESTAMP(6)),
    (5, 'TIRED', '疲惫', 1, UTC_TIMESTAMP(6)),
    (6, 'HOPEFUL', '有希望', 1, UTC_TIMESTAMP(6));

CREATE TABLE post_like (
    post_id BIGINT NOT NULL, user_id BIGINT NOT NULL, created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (post_id, user_id), CONSTRAINT fk_post_like_post FOREIGN KEY (post_id) REFERENCES post (id),
    CONSTRAINT fk_post_like_user FOREIGN KEY (user_id) REFERENCES app_user (id)
) ENGINE=InnoDB;

CREATE TABLE post_favorite (
    post_id BIGINT NOT NULL, user_id BIGINT NOT NULL, created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (post_id, user_id), CONSTRAINT fk_post_favorite_post FOREIGN KEY (post_id) REFERENCES post (id),
    CONSTRAINT fk_post_favorite_user FOREIGN KEY (user_id) REFERENCES app_user (id)
) ENGINE=InnoDB;

CREATE TABLE user_follow (
    follower_id BIGINT NOT NULL, followed_id BIGINT NOT NULL, created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (follower_id, followed_id), CONSTRAINT chk_user_follow_self CHECK (follower_id <> followed_id),
    CONSTRAINT fk_user_follow_follower FOREIGN KEY (follower_id) REFERENCES app_user (id),
    CONSTRAINT fk_user_follow_followed FOREIGN KEY (followed_id) REFERENCES app_user (id)
) ENGINE=InnoDB;
