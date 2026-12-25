package com.iceeboot.framework.service.agent.impl;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.dto.update.agent.AgentEventUpdateDTO;
import com.iceeboot.framework.entity.agent.AgentEventBindingDO;
import com.iceeboot.framework.model.agent.AgentBusinessEvent;
import com.iceeboot.framework.service.agent.*;
import com.iceeboot.framework.service.agent.event.AgentWebhook;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import com.iceeboot.framework.vo.agent.*;
import lombok.RequiredArgsConstructor;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/** 业务事件绑定与幂等触发，沿用业务端已有按编码调用的鉴权、会话及持久化队列。
 * @author CodeIcee
 */
@Service
@RequiredArgsConstructor
public class AgentBusinessEventServiceImpl implements IAgentBusinessEventService {
    private final JdbcTemplate database;
    private final IAgentPersistenceService agents;
    private final AgentClient agentClient;
    private final AgentSecrets secrets;

    /** 先入队再锁定绑定并校验版本，与普通提交保持一致的加锁顺序。 */
    @Override
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public AgentJobVO trigger(AgentBusinessEvent event) {
        if (event == null || event.eventName() == null || !event.eventName().matches("[a-z][a-z0-9_.-]{0,79}")
                || event.eventId() == null || event.eventId().isBlank() || event.eventId().length() > 160) {
            throw new IceeBootException(ResponseMessage.Agent.INVALID_INVOCATION);
        }
        var binding = database.query("""
                SELECT * FROM t_agent_event_binding WHERE enabled=TRUE AND event_name=?
                """, this::binding, event.eventName()).stream().findFirst()
                .orElseThrow(() -> new IceeBootException(ResponseMessage.Agent.EVENT_UNBOUND));
        var agent = agents.agent(binding.agentId());
        if (agent.activeReleaseId() == null || agent.activeReleaseId().isBlank() || !agents.release(agent.activeReleaseId()).agent().enabled()) {
            throw new IceeBootException(ResponseMessage.Agent.EVENT_UNBOUND);
        }
        String requestId = DigestUtils.sha256Hex("event:" + event.eventName() + ":" + event.eventId());
        var job = agentClient.submit(agent.draft().code(), event.input(), event.sessionId(), requestId);
        var current = database.queryForList("""
                SELECT revision FROM t_agent_event_binding WHERE agent_id=? AND enabled=TRUE FOR UPDATE
                """, String.class, binding.agentId());
        if (!current.contains(binding.revision())) throw new IceeBootException(409, ResponseMessage.Agent.EVENT_CONFLICT);
        return job;
    }

    /** 只对已经存在的智能体返回配置。 */
    @Override
    public AgentEventVO settings(long agentId) {
        agents.agent(agentId);
        return view(read(agentId));
    }

    /** 首次绑定使用空白默认配置。 */
    private AgentEventBindingDO read(long agentId) {
        return database.query("SELECT * FROM t_agent_event_binding WHERE agent_id=?", this::binding, agentId)
                .stream().findFirst().orElse(new AgentEventBindingDO(agentId, "", false, "", "", "", "WAITING_HUMAN,ARTIFACT,FINISHED"));
    }

    /** 密文仅在存储和投递层可见。 */
    private AgentEventBindingDO binding(java.sql.ResultSet row, int index) throws java.sql.SQLException {
        return new AgentEventBindingDO(row.getLong("agent_id"), row.getString("event_name"), row.getBoolean("enabled"),
                row.getString("webhook_url"), row.getString("secret_cipher"), row.getString("revision"), row.getString("notice_types"));
    }

    /** 编辑回显不包含真实密钥。 */
    private AgentEventVO view(AgentEventBindingDO row) {
        return new AgentEventVO(row.eventName(), row.enabled(), row.webhookUrl(),
                secrets.mask(row.secretCipher()), row.revision(), java.util.Arrays.stream(row.noticeTypes().split(","))
                        .filter(type -> !type.isEmpty()).toList());
    }

    /** 乐观锁校验，事件名全局唯一，不允许新目的地址复用旧密钥。 */
    @Override
    @Transactional
    public AgentEventVO save(long agentId, AgentEventUpdateDTO request) {
        agents.lockAgent(agentId);
        var original = read(agentId);
        if (!original.revision().equals(request.revision())) throw new IceeBootException(409, ResponseMessage.Agent.EVENT_CONFLICT);
        if (request.noticeTypes() == null || !List.of("WAITING_HUMAN", "ARTIFACT", "FINISHED").containsAll(request.noticeTypes())) {
            throw new IceeBootException(ResponseMessage.Agent.INVALID_INVOCATION);
        }
        String types = String.join(",", request.noticeTypes().stream().distinct().sorted().toList());
        String url = request.webhookUrl().strip();
        String cipher = "";
        if (!url.isEmpty()) {
            AgentWebhook.validate(url);
            String secret = request.secret();
            if (secret == null || AgentSecrets.MASK.equals(secret)) {
                if (!original.webhookUrl().equals(url) || original.secretCipher().isEmpty()) {
                    throw new IceeBootException(ResponseMessage.Agent.EVENT_WEBHOOK_INVALID);
                }
            } else if (secret.strip().length() < 32) {
                throw new IceeBootException(ResponseMessage.Agent.EVENT_WEBHOOK_INVALID);
            }
            cipher = secrets.merge(secret, original.secretCipher());
        }
        if (original.enabled() == request.enabled() && original.eventName().equals(request.eventName())
                && original.webhookUrl().equals(url) && original.secretCipher().equals(cipher) && original.noticeTypes().equals(types)) {
            return view(original);
        }
        String revision = UUID.randomUUID().toString();
        try {
            if (original.revision().isEmpty()) {
                database.update("""
                        INSERT INTO t_agent_event_binding(agent_id,event_name,enabled,webhook_url,secret_cipher,revision,notice_types)
                        VALUES(?,?,?,?,?,?,?)
                        """, agentId, request.eventName(), request.enabled(), url, cipher, revision, types);
            } else {
                int saved = database.update("""
                        UPDATE t_agent_event_binding SET event_name=?,enabled=?,webhook_url=?,secret_cipher=?,revision=?,notice_types=?
                        WHERE agent_id=? AND revision=?
                        """, request.eventName(), request.enabled(), url, cipher, revision, types, agentId, request.revision());
                if (saved != 1) throw new IceeBootException(409, ResponseMessage.Agent.EVENT_CONFLICT);
            }
        } catch (DuplicateKeyException conflict) {
            throw new IceeBootException(409, ResponseMessage.Agent.EVENT_CONFLICT);
        }
        return view(read(agentId));
    }

    /** 一页最多五十条，响应里不返回接收方的报文。 */
    @Override
    public List<AgentDeliveryVO> deliveries(long agentId, int offset) {
        agents.agent(agentId);
        if (offset < 0) throw new IceeBootException(ResponseMessage.Agent.INVALID_INVOCATION);
        return database.query("""
                SELECT d.*, r.event_name FROM t_agent_event_delivery d JOIN t_agent_event_run r ON d.run_id=r.run_id
                WHERE d.agent_id=? ORDER BY d.id DESC LIMIT 50 OFFSET ?
                """, (row, index) -> new AgentDeliveryVO(row.getLong("id"), row.getString("event_name"),
                row.getString("run_id"), row.getString("channel"), row.getString("event_type"),
                row.getString("reference_id"), row.getString("run_status"), row.getString("status"),
                row.getInt("attempts"), row.getLong("next_at"), row.getLong("updated_at"),
                row.getString("detail")), agentId, offset);
    }

    /** 只重置自动重试计数，保留历史投递号和总尝试次数。 */
    @Override
    public void retry(long agentId, long deliveryId) {
        agents.agent(agentId);
        long now = System.currentTimeMillis();
        int changed = database.update("""
                UPDATE t_agent_event_delivery SET status='PENDING',next_at=?,updated_at=?,failures=0,detail='手动重投'
                WHERE agent_id=? AND id=? AND status='FAILED' AND run_id IN (
                    SELECT r.run_id FROM t_agent_event_run r JOIN t_agent_event_binding b ON b.agent_id=r.agent_id
                    WHERE r.agent_id=? AND b.enabled=TRUE AND r.revision=b.revision)
                """, now, now, agentId, deliveryId, agentId);
        if (changed != 1) throw new IceeBootException(409, ResponseMessage.Agent.EVENT_RETRY_REJECTED);
    }
}
