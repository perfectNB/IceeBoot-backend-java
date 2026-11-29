-- MySQL 8. Set @agent_code before running. Durations are milliseconds, over the last 24 hours.
WITH runs AS (
    SELECT id, agent_id, user_id FROM t_agent_run
    WHERE agent_code = BINARY @agent_code AND parent_run_id = ''
      AND started_at >= CURRENT_TIMESTAMP - INTERVAL 1 DAY
), stages AS (
    SELECT p.root_run_id, e.stage AS metric, e.ms
    FROM runs r JOIN t_agent_progress p ON p.root_run_id = BINARY r.id
    JOIN JSON_TABLE(p.payload, '$' COLUMNS (
        event_type VARCHAR(32) PATH '$.type', run_id VARCHAR(64) PATH '$.runId',
        stage VARCHAR(128) PATH '$.callId', status VARCHAR(24) PATH '$.status',
        ms BIGINT PATH '$.durationMs'
    )) e ON BINARY e.run_id = r.id
    WHERE e.event_type = 'PHASE_FINISHED' AND e.status = 'SUCCEEDED'
      AND e.stage IN ('FIRST_REPLY_TEXT', 'SANDBOX_COLD_START', 'SANDBOX_START') AND e.ms IS NOT NULL
), samples AS (
    SELECT metric, ms FROM stages
    UNION ALL
    SELECT 'MEMORY_QUEUE_TO_APPLIED', TIMESTAMPDIFF(MICROSECOND,j.create_time,MIN(c.update_time)) DIV 1000
    FROM runs r JOIN t_agent_memory_update_job j ON j.source_run_id = BINARY r.id
        AND j.source_user_id = BINARY r.user_id AND j.source_agent_id = r.agent_id
    JOIN t_agent_memory_change c ON c.job_id = j.id AND c.status = 'APPLIED' AND c.reviewer_user_id = ''
    WHERE j.status = 'SUCCEEDED' AND j.execution_run_id <> ''
    GROUP BY j.id,j.create_time
), ranked AS (
    SELECT metric, ms, ROW_NUMBER() OVER (PARTITION BY metric ORDER BY ms) AS n,
           COUNT(*) OVER (PARTITION BY metric) AS total FROM samples
), metrics AS (
    SELECT 'FIRST_REPLY_TEXT' AS metric UNION ALL SELECT 'SANDBOX_COLD_START'
    UNION ALL SELECT 'SANDBOX_START' UNION ALL SELECT 'MEMORY_QUEUE_TO_APPLIED'
)
SELECT m.metric, COUNT(r.ms) AS samples,
       MAX(CASE WHEN r.n = CEIL(r.total * 0.50) THEN r.ms END) AS p50_ms,
       MAX(CASE WHEN r.n = CEIL(r.total * 0.95) THEN r.ms END) AS p95_ms
FROM metrics m LEFT JOIN ranked r ON BINARY r.metric = m.metric
GROUP BY m.metric ORDER BY m.metric;
