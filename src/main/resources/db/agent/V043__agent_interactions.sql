ALTER TABLE t_agent_definition ADD COLUMN ask_human_enabled BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE t_agent_definition ADD COLUMN confirm_tools_json TEXT;
CREATE TABLE IF NOT EXISTS t_agent_interaction (
    id VARCHAR(36) PRIMARY KEY,
    run_id VARCHAR(36) NOT NULL,
    actor_run_id VARCHAR(36) NOT NULL,
    agent_code VARCHAR(128) NOT NULL,
    kind VARCHAR(16) NOT NULL,
    tool_name VARCHAR(256) NOT NULL,
    question TEXT NOT NULL,
    options_json TEXT NOT NULL,
    preview TEXT NOT NULL,
    status VARCHAR(16) NOT NULL,
    answer_cipher TEXT,
    expires_at BIGINT NOT NULL,
    created_at BIGINT NOT NULL,
    replied_at BIGINT,
    consumed INT NOT NULL DEFAULT 0,
    KEY idx_agent_interaction_run(run_id,created_at),
    KEY idx_agent_interaction_expiry(status,expires_at)
);
