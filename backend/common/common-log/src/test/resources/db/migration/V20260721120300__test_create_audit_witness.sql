-- C-03 integration: a witness table used by the fail-closed test to verify that an audit
-- insert failure rolls back the surrounding business transaction. This is a test-only
-- migration stored under src/test/resources so it does not ship with the application JAR.

CREATE TABLE audit_witness_record (
    id BIGINT NOT NULL AUTO_INCREMENT,
    payload VARCHAR(255) NOT NULL,
    created_trace_id CHAR(32) NOT NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;