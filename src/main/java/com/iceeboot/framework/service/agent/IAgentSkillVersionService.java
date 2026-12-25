package com.iceeboot.framework.service.agent;

import com.iceeboot.framework.vo.agent.*;

/** 技能版本、来源核对和正式快照单项发布。
 * @author CodeIcee
 */
public interface IAgentSkillVersionService {
    /** 查询历史和当前引用。 */
    AgentSkillHistoryVO history(long id);

    /** 比较两个技能版本。 */
    AgentSkillDiffVO diff(long id, int from, int to);

    /** 恢复到技能库，不直接修改正式智能体。 */
    AgentSkillVO restore(long id, int version, int expectedVersion);

    /** 比较当前内容与原始 GitHub 来源。 */
    AgentSkillDiffVO upstream(long id);

    /** 从现有发布版本派生只替换一个技能的新版本。 */
    AgentReleaseVO publishSkill(long agentId, String expectedReleaseId, long skillId, int version, String user);

    /** 保持其他配置不变，只替换正式主模型。 */
    AgentReleaseVO switchModel(long agentId, String expectedReleaseId, long modelId, String user);
}
