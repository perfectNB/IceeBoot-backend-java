package com.iceeboot.framework.service.agent;

import com.iceeboot.framework.dto.create.agent.AgentRecallDTO;
import com.iceeboot.framework.model.agent.PublishedAgent;
import com.iceeboot.framework.vo.agent.AgentRecallVO;

/** 会话内只读召回。
 * @author CodeIcee
 */
public interface IAgentRecallService {
    /** 已有可见历史时才挂载原文工具。 */
    boolean hasHistory(long agentId, String userId, String sessionId);

    /** 存在允许读取的记忆字段时才挂载记忆工具。 */
    boolean canReadMemory(PublishedAgent release, String userId);

    /** 按登录用户、智能体及会话固定的发布版本检索。 */
    AgentRecallVO search(long agentId, String userId, String sessionId, AgentRecallDTO request);
}
