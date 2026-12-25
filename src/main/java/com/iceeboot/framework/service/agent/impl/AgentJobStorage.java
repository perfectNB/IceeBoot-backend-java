package com.iceeboot.framework.service.agent.impl;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.model.agent.AgentProgress;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import com.iceeboot.framework.vo.agent.AgentJobVO;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** 回执与加密事件块。只有持有用户和智能体编码的请求能打开订阅。
 * @author CodeIcee
 */
@Service
@RequiredArgsConstructor
public class AgentJobStorage {
    private final JdbcTemplate database;
    private final AgentJsonCodec codec;
    private final AgentSecrets secrets;
    private static final RowMapper<AgentJobVO> JOB = (row, index) -> new AgentJobVO(
            row.getString("run_id"), row.getString("session_id"), row.getString("status"), row.getLong("last_sequence"));

    /** 数据库唯一约束裁决并发提交，不保存访问令牌。 */
    public void insert(String id, String user, String code, String session, String request, String fingerprint) {
        database.update("""
                INSERT INTO t_agent_job(run_id,user_id,agent_code,session_id,request_id,fingerprint,status)
                VALUES(?,?,?,?,?,?,'RUNNING')
                """, id, user, code, session, request, fingerprint);
    }

    /** 相同请求号只接受完全相同的原始输入。 */
    public AgentJobVO duplicate(String user, String request, String fingerprint) {
        return database.query("SELECT * FROM t_agent_job WHERE user_id=? AND request_id=? AND fingerprint=?",
                JOB, user, request, fingerprint).stream().findFirst()
                .orElseThrow(() -> new IceeBootException(409, ResponseMessage.Agent.REQUEST_CONFLICT));
    }

    /** 查询时同时核对所有权和路径编码。 */
    public AgentJobVO require(String user, String code, String id) {
        return database.query("SELECT * FROM t_agent_job WHERE run_id=? AND user_id=? AND agent_code=?",
                JOB, id, user, code).stream().filter(job -> id.equals(job.runId())).findFirst()
                .orElseThrow(() -> new IceeBootException(404, ResponseMessage.Agent.RUN_NOT_FOUND));
    }

    /** 分块加密，事件和游标必须一起提交。 */
    @Transactional
    public void append(String id, List<AgentProgress> events, String status) {
        long sequence = events.getLast().sequence();
        String payload = secrets.encrypt(codec.json(events));
        if (database.update("""
                UPDATE t_agent_job SET last_sequence=?,status=?,updated_at=CURRENT_TIMESTAMP
                WHERE run_id=? AND status='RUNNING' AND last_sequence<?
                """, sequence, status, id, sequence) != 1) {
            throw new IceeBootException(409, ResponseMessage.Agent.EXECUTION_CANCELLED);
        }
        database.update("INSERT INTO t_agent_job_chunk(run_id,last_sequence,payload) VALUES(?,?,?)",
                id, sequence, payload);
    }

    /** 游标可落在块内，只重放尚未消费的事件。 */
    public List<AgentProgress> read(String id, long after) {
        return database.query("""
                SELECT payload FROM t_agent_job_chunk WHERE run_id=? AND last_sequence>?
                ORDER BY last_sequence LIMIT 16
                """, (row, index) -> codec.list(secrets.decrypt(row.getString(1)), AgentProgress.class), id, after)
                .stream().flatMap(List::stream).filter(event -> event.sequence() > after).toList();
    }

    /** 首次执行事件到达前也能记录取消请求。 */
    public void cancel(String id) {
        database.update("UPDATE t_agent_job SET cancel_requested=1 WHERE run_id=? AND status='RUNNING'", id);
    }

    /** 没有输出的工具执行期间也要维持心跳。 */
    public void heartbeat(String id) {
        database.update("UPDATE t_agent_job SET updated_at=CURRENT_TIMESTAMP WHERE run_id=? AND status='RUNNING'", id);
    }

    /** 写入失败或节点意外退出时不重放已执行过的工具。 */
    public void fail(String id) {
        database.update("UPDATE t_agent_job SET status='FAILED' WHERE run_id=? AND status='RUNNING'", id);
    }

    /** 失联任务标为中断，历史消息继续由会话表提供，事件块保留一天。 */
    public void sweep() {
        database.update("""
                UPDATE t_agent_job SET status='INTERRUPTED' WHERE status='RUNNING'
                AND updated_at<TIMESTAMPADD(SECOND,-90,CURRENT_TIMESTAMP)
                """);
        database.update("""
                DELETE FROM t_agent_job_chunk WHERE run_id IN
                (SELECT run_id FROM t_agent_job WHERE status<>'RUNNING' AND updated_at<TIMESTAMPADD(DAY,-1,CURRENT_TIMESTAMP))
                """);
    }
}
