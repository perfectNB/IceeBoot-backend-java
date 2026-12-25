package com.iceeboot.framework.service.agent.event;

import com.iceeboot.framework.model.agent.AgentRunNotice;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** 从已提交的任务回执、待办与产物记录构造通知。领取和结束使用尝试次数作为租约版本。
 * @author CodeIcee
 */
@Service
@RequiredArgsConstructor
public class AgentEventOutbox {
    private final JdbcTemplate database;

    /** 两个渠道分别投递，任一渠道失败都不会重新触发另一渠道。
     * @author CodeIcee
     */
    public record Delivery(long id, int attempts, int failures, boolean active, String channel, String url,
            String secretCipher, AgentRunNotice notice) {}

    /** 先取已终止批次，再读取其待办与产物，避免发生快速答复或重启时漏投。 */
    @Transactional
    public void collect() {
        long now = System.currentTimeMillis();
        if (database.queryForList("SELECT 1 FROM t_agent_event_run WHERE closed=FALSE LIMIT 1", Integer.class).isEmpty()) {
            return;
        }
        var closed = database.queryForList("""
                SELECT e.run_id FROM t_agent_event_run e JOIN t_agent_job j ON j.run_id=e.run_id
                WHERE e.closed=FALSE AND j.status IN ('SUCCEEDED','FAILED','TIMED_OUT','CANCELLED','INTERRUPTED')
                LIMIT 100
                """, String.class);
        for (String channel : List.of("SPRING", "WEBHOOK")) {
            boolean local = "SPRING".equals(channel);
            database.update("""
                    INSERT IGNORE INTO t_agent_event_delivery
                      (agent_id,run_id,channel,event_type,reference_id,run_status,next_at,updated_at)
                    SELECT e.agent_id,e.run_id,?,'WAITING_HUMAN',i.id,'WAITING_HUMAN',?,?
                      FROM t_agent_event_run e JOIN t_agent_interaction i ON i.run_id=e.run_id
                      WHERE e.closed=FALSE AND e.notice_types LIKE '%WAITING_HUMAN%' AND (e.webhook=TRUE OR ?=TRUE)
                    """, channel, now, now, local);
            database.update("""
                    INSERT IGNORE INTO t_agent_event_delivery
                      (agent_id,run_id,channel,event_type,reference_id,run_status,next_at,updated_at)
                    SELECT e.agent_id,e.run_id,?,'ARTIFACT',f.file_id,'AVAILABLE',?,?
                      FROM t_agent_event_run e JOIN t_agent_run_file f ON f.run_id=e.run_id
                      WHERE e.closed=FALSE AND f.purpose='OUTPUT' AND e.notice_types LIKE '%ARTIFACT%' AND (e.webhook=TRUE OR ?=TRUE)
                    """, channel, now, now, local);
            if (!closed.isEmpty()) {
                database.batchUpdate("""
                        INSERT IGNORE INTO t_agent_event_delivery
                          (agent_id,run_id,channel,event_type,reference_id,run_status,next_at,updated_at)
                        SELECT e.agent_id,e.run_id,?,'FINISHED',e.run_id,j.status,?,?
                          FROM t_agent_event_run e JOIN t_agent_job j ON j.run_id=e.run_id
                          WHERE e.run_id=? AND e.notice_types LIKE '%FINISHED%' AND (e.webhook=TRUE OR ?=TRUE)
                        """, closed.stream().map(id -> new Object[]{channel, now, now, id, local}).toList());
            }
        }
        if (!closed.isEmpty()) {
            database.batchUpdate("UPDATE t_agent_event_run SET closed=TRUE WHERE run_id=?",
                    closed.stream().map(id -> new Object[]{id}).toList());
        }
    }

    /** 领取超时的投递可在任一节点重试。 */
    public List<Long> pending(long now) {
        return database.queryForList("""
                SELECT id FROM t_agent_event_delivery WHERE status IN ('PENDING','SENDING') AND next_at<=?
                ORDER BY next_at,id LIMIT 20
                """, Long.class, now);
    }

    /** 领取前再次核对绑定版本，已停用、已删除或更换配置的通知只留审计记录。 */
    @Transactional
    public Delivery claim(long id, long now) {
        if (database.update("""
                UPDATE t_agent_event_delivery SET status='SENDING',attempts=attempts+1,next_at=?,updated_at=?
                WHERE id=? AND status IN ('PENDING','SENDING') AND next_at<=?
                """, now + 60000, now, id, now) != 1) return null;
        return database.queryForObject("""
                SELECT d.*,r.event_name,b.webhook_url,b.secret_cipher,b.enabled,a.id AS active_agent
                FROM t_agent_event_delivery d JOIN t_agent_event_run r ON r.run_id=d.run_id
                LEFT JOIN t_agent_event_binding b ON b.agent_id=d.agent_id AND b.revision=r.revision
                LEFT JOIN t_agent_definition a ON a.id=d.agent_id AND a.del_flag=0 WHERE d.id=?
                """, (row, index) -> {
            var notice = new AgentRunNotice(String.valueOf(id), row.getString("event_name"), row.getString("run_id"),
                    row.getString("event_type"), row.getString("reference_id"), row.getString("run_status"));
            return new Delivery(id, row.getInt("attempts"), row.getInt("failures"),
                    row.getBoolean("enabled") && row.getObject("active_agent") != null, row.getString("channel"),
                    row.getString("webhook_url"), row.getString("secret_cipher"), notice);
        }, id);
    }

    /** 第一次失败后按 5 秒、30 秒、5 分钟退避，仍失败则等待手动重投。 */
    public void finish(Delivery delivery, boolean accepted, String detail, long now) {
        int failures = delivery.failures();
        long next = 0;
        String status = "DELIVERED";
        if (!delivery.active()) {
            status = "SKIPPED";
        } else if (!accepted) {
            long[] delay = {5000, 30000, 300000};
            status = "FAILED";
            if (failures < delay.length) {
                next = now + delay[failures];
                status = "PENDING";
            }
            failures++;
        }
        database.update("""
                UPDATE t_agent_event_delivery SET status=?,failures=?,next_at=?,updated_at=?,detail=?
                WHERE id=? AND status='SENDING' AND attempts=?
                """, status, failures, next, now, detail, delivery.id(), delivery.attempts());
    }
}
