CREATE TABLE audit_log (
  id BIGINT NOT NULL AUTO_INCREMENT,
  trace_id CHAR(32) NOT NULL, span_id CHAR(16) NOT NULL, actor_id BIGINT NULL,
  role_snapshot JSON NOT NULL, action VARCHAR(100) NOT NULL, resource_type VARCHAR(64) NOT NULL,
  resource_id VARCHAR(64) NOT NULL, result VARCHAR(16) NOT NULL, error_code VARCHAR(64) NULL,
  duration_ms BIGINT NOT NULL, occurred_at TIMESTAMP(6) NOT NULL,
  PRIMARY KEY (id), KEY idx_audit_trace (trace_id), KEY idx_audit_resource (resource_type, resource_id),
  CONSTRAINT chk_audit_result CHECK (result IN ('SUCCESS','FAILURE','DENIED')),
  CONSTRAINT chk_audit_duration CHECK (duration_ms >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
