package com.iceeboot.framework.service.agent;

import com.iceeboot.framework.model.agent.*;
import com.iceeboot.common.core.domain.PageResult;
import com.iceeboot.framework.vo.agent.AgentOptionVO;

import java.util.List;

/** 智能体定义持久化边界。 */
public interface IAgentDefinitionStorageService {
    List<AgentView> agents();

    PageResult<AgentView> getAgentPage(int page, int size, String keyword, Boolean published);

    List<AgentOptionVO> getAgentOptions();

    AgentView agent(long id);

    AgentView getAgentByCode(String code);

    long saveAgent(AgentSpec agent, long revision);

    void advanceDraftRevision(long id);

    void deleteAgent(long id);

    void lockAgent(long id);
}
