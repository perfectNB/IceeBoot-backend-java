ALTER TABLE t_agent_definition ADD COLUMN fallback_model_config_id BIGINT DEFAULT NULL;
ALTER TABLE t_agent_model ADD COLUMN input_price_per_million DECIMAL(14,6) DEFAULT NULL;
ALTER TABLE t_agent_model ADD COLUMN output_price_per_million DECIMAL(14,6) DEFAULT NULL;
