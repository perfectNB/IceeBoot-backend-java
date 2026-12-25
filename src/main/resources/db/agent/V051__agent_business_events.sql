CREATE TABLE IF NOT EXISTS t_agent_event_binding (
    agent_id BIGINT PRIMARY KEY,
    event_name VARCHAR(80) NOT NULL,
    notice_types VARCHAR(64) NOT NULL DEFAULT 'WAITING_HUMAN,ARTIFACT,FINISHED',
    enabled BOOLEAN NOT NULL,
    webhook_url VARCHAR(512) NOT NULL,
    secret_cipher TEXT NOT NULL,
    revision VARCHAR(36) NOT NULL,
    UNIQUE KEY uk_agent_event_name(event_name)
);
CREATE TABLE IF NOT EXISTS t_agent_event_run (
    run_id VARCHAR(36) PRIMARY KEY,
    agent_id BIGINT NOT NULL,
    event_name VARCHAR(80) NOT NULL,
    notice_types VARCHAR(64) NOT NULL DEFAULT 'WAITING_HUMAN,ARTIFACT,FINISHED',
    revision VARCHAR(36) NOT NULL,
    webhook BOOLEAN NOT NULL,
    closed BOOLEAN NOT NULL DEFAULT FALSE,
    KEY idx_agent_event_pending(closed,run_id)
);
CREATE TABLE IF NOT EXISTS t_agent_event_delivery (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    agent_id BIGINT NOT NULL,
    run_id VARCHAR(36) NOT NULL,
    channel VARCHAR(12) NOT NULL,
    event_type VARCHAR(24) NOT NULL,
    reference_id VARCHAR(64) NOT NULL,
    run_status VARCHAR(24) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempts INT NOT NULL DEFAULT 0,
    failures INT NOT NULL DEFAULT 0,
    next_at BIGINT NOT NULL,
    updated_at BIGINT NOT NULL,
    detail VARCHAR(80) NOT NULL DEFAULT '',
    UNIQUE KEY uk_agent_event_notice(run_id,channel,event_type,reference_id),
    KEY idx_agent_event_dispatch(status,next_at),
    KEY idx_agent_event_history(agent_id,id)
);
