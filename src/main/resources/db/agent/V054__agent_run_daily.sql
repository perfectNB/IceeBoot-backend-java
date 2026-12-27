CREATE TABLE IF NOT EXISTS t_agent_run_daily (
    agent_id BIGINT NOT NULL,
    usage_day DATE NOT NULL,
    run_count BIGINT NOT NULL DEFAULT 0,
    input_tokens BIGINT NOT NULL DEFAULT 0,
    output_tokens BIGINT NOT NULL DEFAULT 0,
    cached_tokens BIGINT,
    PRIMARY KEY (agent_id, usage_day)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 单条 InnoDB 语句回填历史，重复执行时跳过已写入的分组。日期按执行记录的开始时间归属。
INSERT INTO t_agent_run_daily(agent_id,usage_day,run_count,input_tokens,output_tokens,cached_tokens)
SELECT r.agent_id, DATE(r.started_at), COUNT(*), SUM(r.input_tokens), SUM(r.output_tokens), SUM(r.cached_tokens)
FROM t_agent_run r
LEFT JOIN t_agent_run_daily d ON d.agent_id=r.agent_id AND d.usage_day=DATE(r.started_at)
WHERE r.del_flag=0 AND d.agent_id IS NULL
GROUP BY r.agent_id, DATE(r.started_at);
