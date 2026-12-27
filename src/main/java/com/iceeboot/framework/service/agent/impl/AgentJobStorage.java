package com.iceeboot.framework.service.agent.impl;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.model.agent.AgentProgress;
import com.iceeboot.framework.model.agent.InvokeRequest;
import com.iceeboot.framework.service.agent.runtime.RunContinuation;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import com.iceeboot.framework.vo.agent.AgentJobVO;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/** 回执与加密事件块。只有持有用户和智能体编码的请求能打开订阅。
 * @author CodeIcee
 */
@Service
@RequiredArgsConstructor
public class AgentJobStorage {
    @org.springframework.beans.factory.annotation.Value("${iceeboot.agent.transient-retention-days:1}")
    private int retentionDays = 1;

    private final JdbcTemplate database;
    private final AgentJsonCodec codec;
    private final AgentSecrets secrets;
    private static final String RECEIPT = """
            SELECT run_id,session_id,status,last_sequence,result_cipher,fingerprint,
                   CASE WHEN status='QUEUED' THEN
                      (SELECT COUNT(*)+1 FROM t_agent_job q WHERE q.status='QUEUED'
                       AND q.queue_ticket<j.queue_ticket)
                   END AS position_in_queue
            FROM t_agent_job j
            """;

    /** 排队及人工等待期间保留密文，实际执行时清空。
     * @author CodeIcee
     */
    public record Pending(InvokeRequest input, String loginFingerprint, RunContinuation continuation) {
        /** 兼容升级前已排队的请求。 */
        public Pending {
            if (continuation == null) continuation = new RunContinuation();
        }

        /** 新任务使用空检查点。 */
        public Pending(InvokeRequest input, String loginFingerprint) {
            this(input, loginFingerprint, new RunContinuation());
        }
    }

    /** 每次认领使用独立编号，防止过期工作线程提交。
     * @author CodeIcee
     */
    public record Claim(String id, String user, String code, String owner) {}

    /** 回执与最终结果分开存放，增量过期后仍可按用户查询结果。 */
    private AgentJobVO receipt(java.sql.ResultSet row, int index) throws java.sql.SQLException {
        String status = row.getString("status");
        String output = null;
        String error = null;
        String result = row.getString("result_cipher");
        if (result != null) {
            if ("SUCCEEDED".equals(status)) output = secrets.decrypt(result);
            else error = secrets.decrypt(result);
        } else if ("TIMED_OUT".equals(status)) error = ResponseMessage.Agent.JOB_EXPIRED;
        else if ("FAILED".equals(status)) error = ResponseMessage.Agent.EXECUTION_FAILED;
        else if ("INTERRUPTED".equals(status)) error = ResponseMessage.Agent.RUN_INTERRUPTED;
        return new AgentJobVO(row.getString("run_id"), row.getString("session_id"), status,
                row.getLong("last_sequence"), row.getObject("position_in_queue", Integer.class), output, error);
    }

    /** 在短事务内串行分配序号并检查容量，避免并发超卖及同毫秒乱序。 */
    @Transactional
    public AgentJobVO enqueue(String id, String user, String code, String request, String fingerprint,
            Pending pending, int maximum) {
        String encrypted = secrets.encrypt(codec.json(pending));
        database.update("UPDATE t_agent_queue_gate SET ticket=ticket+1 WHERE id=1");
        var existing = duplicate(user, request, fingerprint);
        if (existing != null) return existing;
        Integer count = database.queryForObject("SELECT COUNT(*) FROM t_agent_job WHERE status='QUEUED'", Integer.class);
        if (count != null && count >= maximum) throw new IceeBootException(429, ResponseMessage.Agent.JOB_QUEUE_FULL);
        database.update("""
                INSERT INTO t_agent_job(run_id,user_id,agent_code,session_id,request_id,fingerprint,status,
                                        queued_at,request_cipher,queue_ticket)
                SELECT ?,?,?,?,?,?,'QUEUED',CURRENT_TIMESTAMP(3),?,ticket FROM t_agent_queue_gate WHERE id=1
                """, id, user, code, pending.input().sessionId(), request, fingerprint, encrypted);
        // 同事务为首次入队的业务事件、SDK 与控制台任务固定订阅版本，幂等重试沿用原订阅。
        database.update("""
                INSERT INTO t_agent_event_run(run_id,agent_id,event_name,revision,webhook,notice_types)
                SELECT ?,b.agent_id,b.event_name,b.revision,b.webhook_url<>'',b.notice_types
                FROM t_agent_event_binding b JOIN t_agent_definition a ON b.agent_id=a.id
                WHERE a.code=? AND a.del_flag=0 AND b.enabled=TRUE AND b.notice_types<>''
                """, id, code);
        return require(user, code, id);
    }

    /** 重试时先检查已存在的回执，队列已满也不影响幂等请求。 */
    public AgentJobVO duplicate(String user, String request, String fingerprint) {
        var matches = database.query(RECEIPT + " WHERE user_id=? AND request_id=?", (row, index) -> {
            if (!fingerprint.equals(row.getString("fingerprint"))) {
                throw new IceeBootException(409, ResponseMessage.Agent.REQUEST_CONFLICT);
            }
            return receipt(row, index);
        }, user, request);
        return matches.stream().findFirst().orElse(null);
    }

    /** 查询时同时核对所有权和路径编码。 */
    public AgentJobVO require(String user, String code, String id) {
        return database.query(RECEIPT + " WHERE run_id=? AND user_id=? AND agent_code=?",
                this::receipt, id, user, code).stream().filter(job -> id.equals(job.runId())).findFirst()
                .orElseThrow(() -> new IceeBootException(404, ResponseMessage.Agent.RUN_NOT_FOUND));
    }

    /** 业务 SDK 先按用户查归属，再按实际编码重新鉴权。 */
    public String ownedCode(String user, String id) {
        return database.queryForList("SELECT agent_code FROM t_agent_job WHERE user_id=? AND run_id=?",
                String.class, user, id).stream().findFirst()
                .orElseThrow(() -> new IceeBootException(404, ResponseMessage.Agent.RUN_NOT_FOUND));
    }

    /** 跳过同会话正在运行或更早提交的任务，避免队首阻塞其他会话。 */
    public List<Claim> waiting(int limit, int timeoutSeconds) {
        return database.query("""
                SELECT j.run_id,j.user_id,j.agent_code FROM t_agent_job j
                WHERE j.status='QUEUED' AND j.queued_at>=TIMESTAMPADD(SECOND,-?,CURRENT_TIMESTAMP(3))
                AND (j.claim_until IS NULL OR j.claim_until<CURRENT_TIMESTAMP(3))
                AND NOT EXISTS (SELECT 1 FROM t_agent_job p WHERE p.user_id=j.user_id
                  AND p.agent_code=j.agent_code AND p.session_id=j.session_id
                  AND (p.status IN ('RUNNING','WAITING_HUMAN') OR (p.status='QUEUED' AND
                    p.queue_ticket<j.queue_ticket)))
                ORDER BY j.queue_ticket LIMIT ?
                """, (row, index) -> new Claim(row.getString(1), row.getString(2), row.getString(3),
                        UUID.randomUUID().toString()), timeoutSeconds, limit);
    }

    /** 短租约仅覆盖身份复核阶段，此阶段宕机允许其他节点重新领取。 */
    public boolean claim(Claim job) {
        return database.update("""
                UPDATE t_agent_job SET claim_id=?,claim_until=TIMESTAMPADD(SECOND,30,CURRENT_TIMESTAMP(3))
                WHERE run_id=? AND status='QUEUED' AND (claim_until IS NULL OR claim_until<CURRENT_TIMESTAMP(3))
                """, job.owner(), job.id()) == 1;
    }

    /** 仅认领成功的工作线程解密输入。 */
    public Pending input(Claim job) {
        var rows = database.queryForList("""
                SELECT request_cipher FROM t_agent_job WHERE run_id=? AND claim_id=? AND status='QUEUED'
                """, String.class, job.id(), job.owner());
        if (rows.isEmpty()) return null;
        return codec.read(secrets.decrypt(rows.getFirst()), Pending.class);
    }

    /** 运行栅栏之后禁止自动重放，工具可能已经产生外部副作用。 */
    @Transactional
    public boolean start(Claim job, int timeoutSeconds) {
        boolean started = database.update("""
                UPDATE t_agent_job SET status='RUNNING',updated_at=CURRENT_TIMESTAMP,request_cipher=NULL
                WHERE run_id=? AND status='QUEUED' AND claim_id=? AND claim_until>=CURRENT_TIMESTAMP(3)
                  AND queued_at>=TIMESTAMPADD(SECOND,-?,CURRENT_TIMESTAMP(3))
                """, job.id(), job.owner(), timeoutSeconds) == 1;
        if (started) {
            database.update("""
                    UPDATE t_agent_run SET status='RUNNING',heartbeat_at=CURRENT_TIMESTAMP
                    WHERE root_run_id=? AND status='WAITING_HUMAN'
                    """, job.id());
        }
        return started;
    }

    /** 仅在执行入口拒绝并发、完全没有执行过模型或工具时允许交回。 */
    @Transactional
    public boolean defer(Claim job, Pending pending) {
        boolean deferred = database.update("""
                UPDATE t_agent_job SET status='QUEUED',request_cipher=?,claim_until=NULL,claim_id=NULL
                WHERE run_id=? AND status='RUNNING' AND last_sequence=? AND cancel_requested=0 AND claim_id=?
                """, secrets.encrypt(codec.json(pending)), job.id(), pending.continuation().sequence, job.owner()) == 1;
        if (deferred && pending.continuation().resuming()) {
            database.update("""
                    UPDATE t_agent_run SET status='WAITING_HUMAN' WHERE root_run_id=? AND status='RUNNING'
                    """, job.id());
        }
        return deferred;
    }

    /** 对已领取但尚未启动的异常任务进行有条件的终止。 */
    @Transactional
    public void reject(Claim job, String message) {
        int changed = database.update("""
                UPDATE t_agent_job SET status='FAILED',last_sequence=last_sequence+1,request_cipher=NULL,result_cipher=?,updated_at=CURRENT_TIMESTAMP
                WHERE run_id=? AND claim_id=? AND status='QUEUED'
                """, secrets.encrypt(message), job.id(), job.owner());
        if (changed == 1) endWait(job.id(), "FAILED");
    }

    /** 分块加密，事件和游标必须一起提交。 */
    @Transactional
    public void append(String id, List<AgentProgress> events, String status) {
        long sequence = events.getLast().sequence();
        String payload = secrets.encrypt(codec.json(events));
        String result = null;
        if (!"RUNNING".equals(status)) result = secrets.encrypt(events.getLast().text());
        if (database.update("""
                UPDATE t_agent_job SET last_sequence=?,status=?,result_cipher=?,updated_at=CURRENT_TIMESTAMP
                WHERE run_id=? AND status='RUNNING' AND last_sequence<?
                """, sequence, status, result, id, sequence) != 1) {
            throw new IceeBootException(409, ResponseMessage.Agent.EXECUTION_CANCELLED);
        }
        database.update("INSERT INTO t_agent_job_chunk(run_id,last_sequence,payload) VALUES(?,?,?)",
                id, sequence, payload);
        if (!"RUNNING".equals(status) && !"SUCCEEDED".equals(status)) endWait(id, status);
    }

    /** SDK 已落盘待执行工具。待办、检查点、执行状态和最后事件在一个事务中对外可见。 */
    @Transactional
    public void pause(Claim job, Pending pending, List<AgentProgress> events) {
        RunContinuation checkpoint = pending.continuation();
        checkpoint.sequence = events.getLast().sequence();
        int changed = database.update("""
                UPDATE t_agent_job SET status='WAITING_HUMAN',request_cipher=?,last_sequence=?,
                    claim_id=NULL,claim_until=NULL,updated_at=CURRENT_TIMESTAMP
                WHERE run_id=? AND claim_id=? AND status='RUNNING' AND cancel_requested=0 AND last_sequence<?
                """, secrets.encrypt(codec.json(pending)), checkpoint.sequence, job.id(), job.owner(), checkpoint.sequence);
        if (changed != 1) throw new IceeBootException(409, ResponseMessage.Agent.EXECUTION_CANCELLED);
        for (var wait : checkpoint.pending) {
            var item = wait.item();
            database.update("""
                    INSERT INTO t_agent_interaction(id,run_id,actor_run_id,agent_code,kind,tool_name,
                            question,options_json,preview,status,expires_at,created_at)
                    VALUES(?,?,?,?,?,?,?,?,?,'PENDING',?,?)
                    """, item.id(), job.id(), wait.actor(), item.agentCode(), item.kind(), item.toolName(), item.question(),
                    codec.json(item.options()), item.preview(), item.expiresAt(), System.currentTimeMillis());
        }
        database.update("""
                UPDATE t_agent_run SET status='WAITING_HUMAN' WHERE root_run_id=? AND status='RUNNING'
                """, job.id());
        if (database.update("""
                UPDATE t_agent_message SET status='WAITING_HUMAN' WHERE run_id=? AND role='assistant' AND status='RUNNING'
                """, job.id()) != 1) throw new IceeBootException(409, ResponseMessage.Agent.RUN_INTERRUPTED);
        database.update("INSERT INTO t_agent_job_chunk(run_id,last_sequence,payload) VALUES(?,?,?)",
                job.id(), checkpoint.sequence, secrets.encrypt(codec.json(events)));
    }

    /** 回复操作已锁定任务，保持原排队顺序，避免同会话后续任务抢先执行。 */
    public void requeue(String id, String fingerprint) {
        Integer pending = database.queryForObject("""
                SELECT COUNT(*) FROM t_agent_interaction WHERE run_id=? AND status='PENDING'
                """, Integer.class, id);
        if (pending != null && pending > 0) return;
        String encrypted = database.queryForObject("SELECT request_cipher FROM t_agent_job WHERE run_id=?", String.class, id);
        var previous = codec.read(secrets.decrypt(encrypted), Pending.class);
        var next = new Pending(previous.input(), fingerprint, previous.continuation());
        if (database.update("""
                UPDATE t_agent_job SET status='QUEUED',queued_at=CURRENT_TIMESTAMP(3),request_cipher=?,updated_at=CURRENT_TIMESTAMP
                WHERE run_id=? AND status='WAITING_HUMAN' AND cancel_requested=0
                """, secrets.encrypt(codec.json(next)), id) != 1) {
            throw new IceeBootException(409, ResponseMessage.Agent.HUMAN_CLOSED);
        }
    }

    /** 退出等待后清理原轮次的所有待办，不能把回答或批准带入下一次调用。 */
    private void endWait(String id, String status) {
        database.update("""
                UPDATE t_agent_interaction SET answer_cipher=NULL,consumed=1,
                    status=CASE WHEN status<>'PENDING' THEN status WHEN expires_at<=? THEN 'EXPIRED' ELSE 'CANCELLED' END
                WHERE run_id=? AND consumed=0
                """, System.currentTimeMillis(), id);
        database.update("""
                UPDATE t_agent_run SET status=?,finished_at=CURRENT_TIMESTAMP
                WHERE root_run_id=? AND status IN ('WAITING_HUMAN','RUNNING')
                """, status, id);
        database.update("""
                UPDATE t_agent_message SET status=? WHERE run_id=? AND role='assistant'
                AND status IN ('WAITING_HUMAN','RUNNING')
                """, status, id);
    }

    /** 统一关闭拒绝或超时的整批调用，不再启动工作线程。 */
    public void stopWaiting(String id, String status, String reason) {
        if (database.update("""
                UPDATE t_agent_job SET status=?,request_cipher=NULL,result_cipher=?,last_sequence=last_sequence+1,
                  updated_at=CURRENT_TIMESTAMP WHERE run_id=? AND status='WAITING_HUMAN'
                """, status, secrets.encrypt(reason), id) == 1) endWait(id, status);
    }

    /** 游标可落在块内，只重放尚未消费的事件。 */
    public List<AgentProgress> read(String id, long after) {
        return database.query("""
                SELECT payload FROM t_agent_job_chunk WHERE run_id=? AND last_sequence>?
                ORDER BY last_sequence LIMIT 16
                """, (row, index) -> codec.list(secrets.decrypt(row.getString(1)), AgentProgress.class), id, after)
                .stream().flatMap(List::stream).filter(event -> event.sequence() > after).toList();
    }

    /** 排队和挂起中的请求立即取消，运行中的任务交由执行节点中断。 */
    @Transactional
    public void cancel(String id) {
        int closed = database.update("""
                UPDATE t_agent_job SET cancel_requested=1,request_cipher=NULL,
                    last_sequence=last_sequence+1,status='CANCELLED',updated_at=CURRENT_TIMESTAMP
                WHERE run_id=? AND status IN ('QUEUED','WAITING_HUMAN')
                """, id);
        if (closed == 1) endWait(id, "CANCELLED");
        else database.update("UPDATE t_agent_job SET cancel_requested=1 WHERE run_id=? AND status='RUNNING'", id);
    }

    /** 没有输出的工具执行期间也要维持心跳。 */
    public void heartbeat(String id) {
        database.update("UPDATE t_agent_job SET updated_at=CURRENT_TIMESTAMP WHERE run_id=? AND status='RUNNING'", id);
    }

    /** 写入失败或节点意外退出时不重放已执行过的工具。 */
    @Transactional
    public void fail(String id) {
        if (database.update("""
                UPDATE t_agent_job SET status=CASE WHEN cancel_requested=1 THEN 'CANCELLED' ELSE 'FAILED' END,
                    last_sequence=last_sequence+1 WHERE run_id=? AND status='RUNNING'
                """, id) == 1) {
            String status = database.queryForObject("SELECT status FROM t_agent_job WHERE run_id=?", String.class, id);
            endWait(id, status);
        }
    }

    /** 清理过期队列，未执行任务不会进入模型账本。 */
    public void expireQueue(int seconds) {
        database.update("""
                UPDATE t_agent_job SET status='TIMED_OUT',last_sequence=last_sequence+1,request_cipher=NULL,updated_at=CURRENT_TIMESTAMP
                WHERE status='QUEUED' AND queued_at<TIMESTAMPADD(SECOND,-?,CURRENT_TIMESTAMP(3))
                """, seconds);
    }

    /** 如果回复已提交而事件批次尚未落盘，直接从终态检查点恢复，避免重复调用工具。 */
    @Transactional
    public void sweep() {
        List<String> completed = database.queryForList("""
                SELECT j.run_id FROM t_agent_job j JOIN t_agent_message m ON m.run_id=j.run_id AND m.user_id=j.user_id
                WHERE j.status='RUNNING' AND j.updated_at<TIMESTAMPADD(SECOND,-90,CURRENT_TIMESTAMP)
                  AND m.role='assistant' AND m.status='SUCCEEDED'
                """, String.class);
        for (String id : completed) {
            String output = database.queryForObject("""
                    SELECT content FROM t_agent_message WHERE run_id=? AND role='assistant' AND status='SUCCEEDED'
                    """, String.class, id);
            database.update("""
                    UPDATE t_agent_job SET status='SUCCEEDED',result_cipher=?,last_sequence=last_sequence+1
                    WHERE run_id=? AND status='RUNNING' AND updated_at<TIMESTAMPADD(SECOND,-90,CURRENT_TIMESTAMP)
                    """, secrets.encrypt(output), id);
        }
        database.update("""
                UPDATE t_agent_job SET status='INTERRUPTED',last_sequence=last_sequence+1 WHERE status='RUNNING'
                AND updated_at<TIMESTAMPADD(SECOND,-90,CURRENT_TIMESTAMP)
                """);
        // 节点意外退出时关闭失联待办，清除短暂存放的加密回答。
        long now = System.currentTimeMillis();
        var expired = database.queryForList("""
                SELECT j.run_id FROM t_agent_job j WHERE j.status='WAITING_HUMAN' AND EXISTS (
                    SELECT 1 FROM t_agent_interaction i WHERE i.run_id=j.run_id AND i.consumed=0 AND i.expires_at<=?)
                """, String.class, now);
        for (String id : expired) stopWaiting(id, "TIMED_OUT", ResponseMessage.Agent.HUMAN_TIMEOUT);
        var abandoned = database.query("""
                SELECT j.run_id,j.status FROM t_agent_job j JOIN t_agent_message m ON m.run_id=j.run_id
                WHERE m.role='assistant' AND m.status='WAITING_HUMAN'
                  AND j.status NOT IN ('RUNNING','WAITING_HUMAN','QUEUED')
                """, (row, index) -> java.util.Map.entry(row.getString(1), row.getString(2)));
        for (var item : abandoned) endWait(item.getKey(), item.getValue());
        database.update("""
                UPDATE t_agent_interaction SET consumed=1,answer_cipher=NULL,
                    status=CASE WHEN status<>'PENDING' THEN status WHEN expires_at<=? THEN 'EXPIRED' ELSE 'CANCELLED' END
                WHERE consumed=0 AND (expires_at<=? OR run_id IN (
                    SELECT run_id FROM t_agent_job WHERE status NOT IN ('WAITING_HUMAN','QUEUED','RUNNING') OR cancel_requested=1))
                """, now, now);
        // 每轮只清理已消费交互与终态事件块，保留对话、执行和计费账本。
        int days = Math.max(1, retentionDays);
        database.update("DELETE FROM t_agent_interaction WHERE consumed=1 AND expires_at<? LIMIT 500",
                now - java.time.Duration.ofDays(days).toMillis());
        database.update("""
                DELETE FROM t_agent_job_chunk WHERE run_id IN
                (SELECT run_id FROM t_agent_job WHERE status NOT IN ('WAITING_HUMAN','QUEUED','RUNNING') AND updated_at<TIMESTAMPADD(DAY,-?,CURRENT_TIMESTAMP))
                LIMIT 1000
                """, days);
    }
}
