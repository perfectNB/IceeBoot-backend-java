ALTER TABLE t_agent_sandbox_template ADD COLUMN provider VARCHAR(64) NOT NULL DEFAULT 'aliyun-e2b';

CREATE TABLE IF NOT EXISTS t_agent_sandbox_connection (
    code VARCHAR(64) PRIMARY KEY,
    name VARCHAR(120) NOT NULL,
    engine VARCHAR(32) NOT NULL,
    endpoint VARCHAR(512) NOT NULL,
    domain VARCHAR(255) NOT NULL,
    credential TEXT NOT NULL,
    enabled BOOLEAN NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1
);
