CREATE TABLE IF NOT EXISTS t_agent_queue_gate (
    id INT PRIMARY KEY,
    ticket BIGINT NOT NULL
);
INSERT INTO t_agent_queue_gate(id,ticket) VALUES(1,0) ON DUPLICATE KEY UPDATE id=1;
ALTER TABLE t_agent_job ADD COLUMN queue_ticket BIGINT DEFAULT NULL;
ALTER TABLE t_agent_job ADD COLUMN request_cipher LONGTEXT;
ALTER TABLE t_agent_job ADD COLUMN result_cipher LONGTEXT;
ALTER TABLE t_agent_job ADD COLUMN queued_at DATETIME(3) DEFAULT NULL;
ALTER TABLE t_agent_job ADD COLUMN claim_id VARCHAR(36) DEFAULT NULL;
ALTER TABLE t_agent_job ADD COLUMN claim_until DATETIME(3) DEFAULT NULL;
ALTER TABLE t_agent_job ADD INDEX idx_job_queue(status,queue_ticket);
ALTER TABLE t_agent_job ADD INDEX idx_job_session(user_id,agent_code,session_id,status);
