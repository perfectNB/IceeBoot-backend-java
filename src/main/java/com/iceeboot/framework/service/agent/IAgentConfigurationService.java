package com.iceeboot.framework.service.agent;

import com.iceeboot.framework.enums.agent.CapabilityKind;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.common.core.domain.PageResult;
import com.iceeboot.framework.vo.agent.AgentOptionVO;
import com.iceeboot.framework.dto.update.agent.MemoryRequest;
import com.iceeboot.framework.dto.update.agent.AgentPublishDTO;

import java.util.List;

/** 智能体配置校验、密钥保护与事务发布服务。 */
public interface IAgentConfigurationService {
    List<ModelConfig> models();

    ModelConfig saveModel(ModelConfig model);

    List<Capability> capabilities();

    List<Capability> capabilities(CapabilityKind kind);

    Capability capability(long id);

    Capability saveCapability(Capability capability);

    /** 测试未保存的 MCP 连接，凭据始终留在服务端。 */
    List<com.iceeboot.framework.vo.agent.AgentMcpToolVO> discoverMcp(
            Long id, String url, java.util.Map<String, String> headers);

    List<AgentView> agents();

    PageResult<AgentView> getAgentPage(int page, int size, String keyword, Boolean published);

    List<AgentOptionVO> getAgentOptions();

    AgentView agent(long id);

    AgentView saveAgent(AgentSpec agent);

    AgentView saveDraft(AgentSpec agent, Long revision, MemoryRequest.PolicyDTO privatePolicy,
            MemoryRequest.PolicyDTO sharedPolicy);

    ReleaseView publish(long id, String user);

    ReleaseView publish(long id, String user, AgentPublishDTO expected);
    /** 在指定正式快照上单独更新技能或主模型。 */
    ReleaseView publishChange(long id, String expectedReleaseId, Capability skill, Long modelId, String user);
    PublishedAgent preview(long id);
    ReleaseView rollback(long id,String releaseId,String user);
}
