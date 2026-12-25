package com.iceeboot.framework.service.agent.impl;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.model.agent.Caller;
import com.iceeboot.framework.service.agent.IAgentInteractionService;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import com.iceeboot.framework.vo.agent.AgentInteractionVO;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;

/** 以根任务限定人机交互，单次回答只能由创建待办的运行消费。
 * @author CodeIcee
 */
@Service
@RequiredArgsConstructor
public class AgentInteractionServiceImpl implements IAgentInteractionService {
    private final JdbcTemplate database;
    private final AgentJsonCodec codec;
    private final AgentSecrets secrets;
    private final AgentJobStorage jobs;

    /** 只有尚未取消的后台任务可挂起，同步调用和定时任务不能自动放行。 */
    @Override
    public void open(AgentInteractionVO item, String actorRunId, Caller caller) {
        int inserted = database.update("""
                INSERT INTO t_agent_interaction(id,run_id,actor_run_id,agent_code,kind,tool_name,
                        question,options_json,preview,status,expires_at,created_at)
                SELECT ?,run_id,?,?,?,?,?,?,?,'PENDING',?,? FROM t_agent_job
                WHERE run_id=? AND user_id=? AND status='RUNNING' AND cancel_requested=0
                """, item.id(), actorRunId, item.agentCode(), item.kind(), item.toolName(), item.question(),
                codec.json(item.options()), item.preview(), item.expiresAt(), System.currentTimeMillis(),
                item.runId(), caller.userId());
        if (inserted != 1) throw new IceeBootException(409, ResponseMessage.Agent.HUMAN_REQUIRED);
    }

    /** 查询时投影过期与取消状态，回答内容不进入控制台历史。 */
    @Override
    public List<AgentInteractionVO> list(String code, String runId, Caller caller) {
        jobs.require(caller.userId(), code, runId);
        return database.query("""
                SELECT i.id,i.agent_code,i.kind,i.question,i.options_json,i.tool_name,i.preview,i.expires_at,
                       CASE WHEN i.status<>'PENDING' THEN i.status
                            WHEN i.expires_at<=? THEN 'EXPIRED'
                            WHEN j.status<>'RUNNING' OR j.cancel_requested=1 THEN 'CANCELLED'
                            ELSE i.status END display_status
                FROM t_agent_interaction i JOIN t_agent_job j ON i.run_id=j.run_id
                WHERE j.user_id=? AND j.agent_code=? AND j.run_id=? ORDER BY i.created_at,i.id
                """, (row, index) -> new AgentInteractionVO(row.getString("id"), runId, row.getString("agent_code"),
                row.getString("kind"), row.getString("display_status"), row.getString("question"),
                codec.list(row.getString("options_json"), String.class), row.getString("tool_name"),
                row.getString("preview"), row.getLong("expires_at")), System.currentTimeMillis(), caller.userId(), code, runId);
    }

    /** 更新条件一次核对归属、运行状态、待办类型和有效期，并发答复只接受第一份。 */
    @Override
    public void reply(String code, String runId, String id, Caller caller, String answer, Boolean approved) {
        String kind = "QUESTION";
        String status = "ANSWERED";
        String encrypted = null;
        if (approved == null) {
            if (answer == null || answer.isBlank() || answer.length() > 2000) {
                throw new IceeBootException(400, ResponseMessage.Agent.HUMAN_INVALID);
            }
            encrypted = secrets.encrypt(answer.strip());
        } else {
            if (answer != null) throw new IceeBootException(400, ResponseMessage.Agent.HUMAN_INVALID);
            kind = "CONFIRM";
            status = "REJECTED";
            if (approved) status = "APPROVED";
        }
        long now = System.currentTimeMillis();
        int updated = database.update("""
                UPDATE t_agent_interaction SET status=?,answer_cipher=?,replied_at=?
                WHERE id=? AND run_id=? AND kind=? AND status='PENDING' AND expires_at>?
                  AND EXISTS (SELECT 1 FROM t_agent_job j WHERE j.run_id=? AND j.user_id=?
                     AND j.agent_code=? AND j.status='RUNNING' AND j.cancel_requested=0)
                """, status, encrypted, now, id, runId, kind, now, runId, caller.userId(), code);
        if (updated != 1) throw new IceeBootException(409, ResponseMessage.Agent.HUMAN_CLOSED);
    }

    /** 每次检查只读取一行，不在等待期间占用数据库连接或行锁。 */
    @Override
    public String consume(String id, String actorRunId, Caller caller) {
        long now = System.currentTimeMillis();
        var reply = database.query("""
                SELECT i.status,i.answer_cipher,i.expires_at FROM t_agent_interaction i
                JOIN t_agent_job j ON j.run_id=i.run_id
                WHERE i.id=? AND i.actor_run_id=? AND i.consumed=0 AND j.user_id=?
                  AND j.status='RUNNING' AND j.cancel_requested=0
                """, (row, index) -> new Reply(row.getString(1), row.getString(2), row.getLong(3)),
                id, actorRunId, caller.userId()).stream().findFirst()
                .orElseThrow(() -> new IceeBootException(409, ResponseMessage.Agent.EXECUTION_CANCELLED));
        if (reply.expiresAt() <= now) throw new IceeBootException(408, ResponseMessage.Agent.HUMAN_TIMEOUT);
        if ("PENDING".equals(reply.status())) return null;
        if ("REJECTED".equals(reply.status())) throw new IceeBootException(409, ResponseMessage.Agent.HUMAN_REJECTED);
        String decision = "APPROVED";
        if ("ANSWERED".equals(reply.status())) decision = secrets.decrypt(reply.cipher());
        int updated = database.update("""
                UPDATE t_agent_interaction SET consumed=1,answer_cipher=NULL
                WHERE id=? AND actor_run_id=? AND consumed=0 AND status IN ('APPROVED','ANSWERED')
                  AND expires_at>? AND run_id IN (SELECT run_id FROM t_agent_job
                      WHERE user_id=? AND status='RUNNING' AND cancel_requested=0)
                """, id, actorRunId, System.currentTimeMillis(), caller.userId());
        if (updated != 1) throw new IceeBootException(409, ResponseMessage.Agent.HUMAN_CLOSED);
        return decision;
    }

    /** 只保留决定和时间，已作答但未消费的内容也要清除。 */
    @Override
    public void close(String id) {
        database.update("""
                UPDATE t_agent_interaction SET answer_cipher=NULL,consumed=1,
                    status=CASE WHEN status<>'PENDING' THEN status WHEN expires_at<=? THEN 'EXPIRED' ELSE 'CANCELLED' END
                WHERE id=? AND consumed=0
                """, System.currentTimeMillis(), id);
    }

    /** 内部读取加密答复，禁止将此对象作为响应。
     * @author CodeIcee
     */
    private record Reply(String status, String cipher, long expiresAt) {}
}
