package com.iceeboot.framework.service.agent;

import com.iceeboot.framework.dto.update.agent.AgentEventUpdateDTO;
import com.iceeboot.framework.model.agent.AgentBusinessEvent;
import com.iceeboot.framework.vo.agent.*;

import java.util.List;

/** 业务事件入队与超级管理员配置。
 * @author CodeIcee
 */
public interface IAgentBusinessEventService {
    /** 在当前登录请求事务内触发并返回幂等回执。 */
    AgentJobVO trigger(AgentBusinessEvent event);

    /** 查看绑定配置。 */
    AgentEventVO settings(long agentId);

    /** 保存绑定配置。 */
    AgentEventVO save(long agentId, AgentEventUpdateDTO request);

    /** 按时间倒序读取投递日志。 */
    List<AgentDeliveryVO> deliveries(long agentId, int offset);

    /** 重新发送单条失败通知，不能重新触发智能体。 */
    void retry(long agentId, long deliveryId);
}
