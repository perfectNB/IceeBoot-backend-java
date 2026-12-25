ALTER TABLE t_agent_sandbox_template ADD COLUMN max_lifetime_seconds INT NOT NULL DEFAULT 0;

CREATE TABLE IF NOT EXISTS t_agent_sandbox_instance (
    id VARCHAR(36) PRIMARY KEY,
    platform_hash CHAR(64) NOT NULL,
    scope_hash CHAR(64) NOT NULL,
    agent_id BIGINT NOT NULL,
    user_id VARCHAR(64) NOT NULL,
    session_id VARCHAR(100) NOT NULL,
    template_id VARCHAR(255) NOT NULL,
    connection_ciphertext LONGTEXT NOT NULL,
    owner_id VARCHAR(36) NOT NULL,
    status VARCHAR(16) NOT NULL,
    created_at BIGINT NOT NULL,
    expires_at BIGINT NOT NULL,
    idle_until BIGINT NOT NULL DEFAULT 0,
    reuse_count INT NOT NULL DEFAULT 0,
    last_start_millis BIGINT NOT NULL DEFAULT 0,
    KEY idx_sandbox_claim(scope_hash,status,idle_until),
    KEY idx_sandbox_cleanup(platform_hash,status,idle_until),
    KEY idx_sandbox_expiry(expires_at)
);
