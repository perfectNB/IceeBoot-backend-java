CREATE TABLE IF NOT EXISTS t_agent_job (
    run_id VARCHAR(36) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    agent_code VARCHAR(128) NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    fingerprint VARCHAR(64) NOT NULL,
    session_id VARCHAR(100) NOT NULL,
    status VARCHAR(20) NOT NULL,
    cancel_requested INT NOT NULL DEFAULT 0,
    last_sequence BIGINT NOT NULL DEFAULT 0,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_agent_request(user_id,request_id),
    KEY idx_job_status(status,updated_at)
);
CREATE TABLE IF NOT EXISTS t_agent_job_chunk (
    run_id VARCHAR(36) NOT NULL,
    last_sequence BIGINT NOT NULL,
    payload LONGTEXT NOT NULL,
    PRIMARY KEY(run_id,last_sequence)
);
ALTER TABLE t_agent_sandbox_template ADD COLUMN idle_seconds INT NOT NULL DEFAULT 0;
ALTER TABLE t_agent_sandbox_template ADD COLUMN lazy_start TINYINT NOT NULL DEFAULT 0;
