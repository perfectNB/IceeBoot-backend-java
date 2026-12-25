package com.iceeboot.framework.service.agent;
import com.iceeboot.framework.vo.agent.AgentRecoveryVO;
public interface IAgentRecoveryService {
    /** 根据当前会话的发布版本列出允许选择的技能。 */
    java.util.List<com.iceeboot.framework.vo.agent.AgentSkillChoiceVO> skills(long agent, String user, String session);
    AgentRecoveryVO prepare(long agent,String user,String session,String run);
}
