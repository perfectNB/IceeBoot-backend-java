ALTER TABLE t_agent_memory_policy ADD COLUMN background_extraction TINYINT NOT NULL DEFAULT 0;
ALTER TABLE t_agent_memory_policy ADD COLUMN expiry_days TEXT NULL;
