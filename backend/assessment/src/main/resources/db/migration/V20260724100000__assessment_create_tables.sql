CREATE TABLE assessment_scale (
    id BIGINT NOT NULL,
    code VARCHAR(20) NOT NULL,
    display_name VARCHAR(80) NOT NULL,
    purpose VARCHAR(200) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_assessment_scale_code (code)
) ENGINE=InnoDB;

CREATE TABLE assessment_scale_version (
    id BIGINT NOT NULL,
    scale_id BIGINT NOT NULL,
    version VARCHAR(30) NOT NULL,
    scoring_version VARCHAR(30) NOT NULL,
    locale VARCHAR(20) NOT NULL,
    recall_period VARCHAR(80) NOT NULL,
    question_count SMALLINT NOT NULL,
    source_name VARCHAR(200) NOT NULL,
    rights_note VARCHAR(500) NOT NULL,
    published_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_assessment_scale_version (scale_id, version),
    CONSTRAINT fk_assessment_scale_version_scale FOREIGN KEY (scale_id) REFERENCES assessment_scale (id)
) ENGINE=InnoDB;

CREATE TABLE assessment_question (
    id BIGINT NOT NULL,
    scale_version_id BIGINT NOT NULL,
    code VARCHAR(30) NOT NULL,
    position SMALLINT NOT NULL,
    content VARCHAR(500) NOT NULL,
    risk_sensitive BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (id),
    UNIQUE KEY uk_assessment_question_code (scale_version_id, code),
    UNIQUE KEY uk_assessment_question_position (scale_version_id, position),
    CONSTRAINT fk_assessment_question_version FOREIGN KEY (scale_version_id) REFERENCES assessment_scale_version (id)
) ENGINE=InnoDB;

CREATE TABLE assessment_option (
    id BIGINT NOT NULL,
    scale_version_id BIGINT NOT NULL,
    option_value SMALLINT NOT NULL,
    position SMALLINT NOT NULL,
    label VARCHAR(100) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_assessment_option_value (scale_version_id, option_value),
    UNIQUE KEY uk_assessment_option_position (scale_version_id, position),
    CONSTRAINT fk_assessment_option_version FOREIGN KEY (scale_version_id) REFERENCES assessment_scale_version (id)
) ENGINE=InnoDB;

CREATE TABLE assessment_submission (
    id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    scale_code VARCHAR(20) NOT NULL,
    scale_version VARCHAR(30) NOT NULL,
    scoring_version VARCHAR(30) NOT NULL,
    answers_ciphertext LONGBLOB NULL,
    raw_score SMALLINT NOT NULL,
    standardized_score SMALLINT NULL,
    severity_code VARCHAR(40) NOT NULL,
    severity_label VARCHAR(80) NOT NULL,
    risk_level VARCHAR(20) NOT NULL,
    risk_message VARCHAR(1000) NULL,
    interpretation_status VARCHAR(20) NOT NULL,
    interpretation_ciphertext LONGBLOB NULL,
    interpretation_model VARCHAR(100) NULL,
    prompt_version VARCHAR(50) NULL,
    idempotency_key VARCHAR(100) NOT NULL,
    deleted_at TIMESTAMP(6) NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    created_trace_id CHAR(32) NOT NULL,
    updated_trace_id CHAR(32) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_assessment_submission_idempotency (user_id, idempotency_key),
    KEY idx_assessment_submission_history (user_id, deleted_at, created_at DESC, id DESC),
    CONSTRAINT fk_assessment_submission_user FOREIGN KEY (user_id) REFERENCES app_user (id),
    CONSTRAINT chk_assessment_interpretation_status CHECK (interpretation_status IN ('PENDING', 'READY', 'FALLBACK', 'FAILED')),
    CONSTRAINT chk_assessment_risk_level CHECK (risk_level IN ('NONE', 'HIGH'))
) ENGINE=InnoDB;

CREATE TABLE assessment_ai_call (
    id BIGINT NOT NULL,
    submission_id BIGINT NOT NULL,
    provider VARCHAR(40) NOT NULL,
    model VARCHAR(100) NOT NULL,
    prompt_version VARCHAR(50) NOT NULL,
    status VARCHAR(20) NOT NULL,
    latency_ms BIGINT NOT NULL,
    prompt_tokens INT NULL,
    completion_tokens INT NULL,
    error_code VARCHAR(80) NULL,
    created_at TIMESTAMP(6) NOT NULL,
    created_trace_id CHAR(32) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_assessment_ai_call_submission (submission_id, created_at DESC),
    CONSTRAINT fk_assessment_ai_call_submission FOREIGN KEY (submission_id) REFERENCES assessment_submission (id),
    CONSTRAINT chk_assessment_ai_call_status CHECK (status IN ('READY', 'FALLBACK', 'FAILED'))
) ENGINE=InnoDB;

INSERT INTO assessment_scale (id, code, display_name, purpose, enabled, created_at) VALUES
    (81001, 'PHQ9', 'PHQ-9', '了解最近两周抑郁相关症状的频率', TRUE, UTC_TIMESTAMP(6)),
    (81002, 'GAD7', 'GAD-7', '了解最近两周焦虑相关症状的频率', TRUE, UTC_TIMESTAMP(6)),
    (81003, 'WHO5', 'WHO-5', '回顾最近两周的主观幸福感', TRUE, UTC_TIMESTAMP(6));

INSERT INTO assessment_scale_version
    (id, scale_id, version, scoring_version, locale, recall_period, question_count, source_name, rights_note, published_at) VALUES
    (81101, 81001, '1.0-zh-CN', '1.0', 'zh-CN', '最近两周', 9, 'PHQ-9 standard scoring', '生产发布前复核中文版本来源和授权记录', UTC_TIMESTAMP(6)),
    (81102, 81002, '1.0-zh-CN', '1.0', 'zh-CN', '最近两周', 7, 'GAD-7 standard scoring', '生产发布前复核中文版本来源和授权记录', UTC_TIMESTAMP(6)),
    (81103, 81003, '1.0-zh-CN', '1.0', 'zh-CN', '最近两周', 5, 'WHO-5 standard scoring', '生产发布前复核中文版本来源和授权记录', UTC_TIMESTAMP(6));

INSERT INTO assessment_question (id, scale_version_id, code, position, content, risk_sensitive) VALUES
    (81201, 81101, 'PHQ9_Q1', 1, '做事时提不起劲或没有兴趣', FALSE),
    (81202, 81101, 'PHQ9_Q2', 2, '感到心情低落、沮丧或绝望', FALSE),
    (81203, 81101, 'PHQ9_Q3', 3, '入睡困难、睡不安稳或睡眠过多', FALSE),
    (81204, 81101, 'PHQ9_Q4', 4, '感觉疲倦或没有活力', FALSE),
    (81205, 81101, 'PHQ9_Q5', 5, '食欲不振或吃得太多', FALSE),
    (81206, 81101, 'PHQ9_Q6', 6, '觉得自己很糟，或觉得自己失败、让自己或家人失望', FALSE),
    (81207, 81101, 'PHQ9_Q7', 7, '对事物专注有困难，例如阅读或看电视时', FALSE),
    (81208, 81101, 'PHQ9_Q8', 8, '动作或说话变得缓慢，或相反地烦躁、坐立不安', FALSE),
    (81209, 81101, 'PHQ9_Q9', 9, '有不如死去或用某种方式伤害自己的想法', TRUE),
    (81210, 81102, 'GAD7_Q1', 1, '感到紧张、焦虑或急切', FALSE),
    (81211, 81102, 'GAD7_Q2', 2, '不能停止或控制担忧', FALSE),
    (81212, 81102, 'GAD7_Q3', 3, '对各种各样的事情担忧过多', FALSE),
    (81213, 81102, 'GAD7_Q4', 4, '很难放松下来', FALSE),
    (81214, 81102, 'GAD7_Q5', 5, '由于不安而无法静坐', FALSE),
    (81215, 81102, 'GAD7_Q6', 6, '变得容易烦恼或急躁', FALSE),
    (81216, 81102, 'GAD7_Q7', 7, '感到似乎将有可怕的事情发生而害怕', FALSE),
    (81217, 81103, 'WHO5_Q1', 1, '我感到心情愉快、精神良好', FALSE),
    (81218, 81103, 'WHO5_Q2', 2, '我感到平静和放松', FALSE),
    (81219, 81103, 'WHO5_Q3', 3, '我感到充满活力', FALSE),
    (81220, 81103, 'WHO5_Q4', 4, '我醒来时感到清新并得到充分休息', FALSE),
    (81221, 81103, 'WHO5_Q5', 5, '我的日常生活中充满令我感兴趣的事物', FALSE);

INSERT INTO assessment_option (id, scale_version_id, option_value, position, label) VALUES
    (81301, 81101, 0, 1, '完全没有'), (81302, 81101, 1, 2, '有几天'),
    (81303, 81101, 2, 3, '一半以上时间'), (81304, 81101, 3, 4, '几乎每天'),
    (81305, 81102, 0, 1, '完全没有'), (81306, 81102, 1, 2, '有几天'),
    (81307, 81102, 2, 3, '一半以上时间'), (81308, 81102, 3, 4, '几乎每天'),
    (81309, 81103, 5, 1, '所有时间'), (81310, 81103, 4, 2, '大部分时间'),
    (81311, 81103, 3, 3, '超过一半时间'), (81312, 81103, 2, 4, '少于一半时间'),
    (81313, 81103, 1, 5, '偶尔'), (81314, 81103, 0, 6, '完全没有');
