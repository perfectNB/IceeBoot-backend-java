package com.iceeboot.framework.service.agent.impl;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.core.domain.PageResult;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.entity.agent.*;
import com.iceeboot.framework.enums.agent.*;
import com.iceeboot.framework.mapper.agent.*;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.*;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import com.iceeboot.framework.vo.agent.AgentOptionVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;

/** 负责智能体定义数据，事务边界保持在公开服务方法。 */
@Service
@RequiredArgsConstructor
public class AgentDefinitionStorageServiceImpl implements IAgentDefinitionStorageService {
    private final AgentDefinitionMapper agents;
    private final AgentJsonCodec codec;

    private static <T> T required(T value, String message) {
        if (value == null) throw new IceeBootException(message);
        return value;
    }

    private static void changed(int affected, String message) {
        if (affected != 1) throw new IceeBootException(message);
    }

    @Override
    public List<AgentView> agents() {
        return views(agents.selectDirectoryIds(null, null, 0, 1000));
    }

    private List<AgentView> views(List<Long> ids) {
        return ids.isEmpty() ? List.of() : agents.selectWithStats(ids).stream().map(this::view).toList();
    }

    @Override
    public List<AgentOptionVO> getAgentOptions() {
        return agents.selectOptions();
    }

    @Override
    public PageResult<AgentView> getAgentPage(int page, int size, String keyword, Boolean published) {
        long count = agents.countDirectory(keyword, published);
        long offset = (long) (page - 1) * size;
        List<AgentView> rows = offset >= count ? List.of()
                : views(agents.selectDirectoryIds(keyword, published, offset, size));
        return PageResult.of(rows, count, (long) page, (long) size);
    }

    @Override
    public AgentView agent(long id) {
        return agents.selectWithStats(List.of(id)).stream()
                .findFirst()
                .map(this::view)
                .orElseThrow(() -> new IceeBootException(ResponseMessage.Agent.AGENT_NOT_FOUND));
    }

    /** 按编码调用不加载统计字段。 */
    @Override
    public AgentView getAgentByCode(String code) {
        return agents.selectForExecution(code)
                .map(this::view)
                .orElseThrow(() -> new IceeBootException(ResponseMessage.Agent.AGENT_NOT_FOUND));
    }

    /** 保存草稿及其人工协作和知识库规则，不影响已发布的版本。 */
    @Override
    public long saveAgent(AgentSpec a, long revision) {
        AgentDefinitionDO row = new AgentDefinitionDO();
        row.setId(a.id());
        row.setCode(a.code());
        row.setName(a.name());
        row.setDescription(a.description());
        row.setEnabled(a.enabled());
        row.setAvatar(a.avatar());
        row.setPrompt(a.prompt());
        row.setModelConfigId(a.modelConfigId());
        row.setFallbackModelConfigId(a.fallbackModelConfigId());
        row.setMaxRounds(a.maxRounds());
        row.setSandboxEnabled(a.sandboxEnabled());
        row.setSandboxTemplateId(a.sandboxTemplateId());
        row.setPlanMode(a.planMode());
        row.setAskHumanEnabled(a.askHumanEnabled());
        row.setConfirmToolsJson(codec.json(a.confirmTools()));
        row.setRunLimitsJson(codec.json(a.runLimits()));
        row.setKnowledgeSearchJson(codec.json(a.knowledgeSearch()));
        row.setOutputFormat(a.outputFormat().name());
        row.setOutputSchemaJson(codec.json(a.outputSchema()));
        row.setGenerationJson(codec.json(a.generation()));
        row.setSkillIdsJson(codec.json(a.skillIds()));
        row.setToolIdsJson(codec.json(a.toolIds()));
        row.setMcpIdsJson(codec.json(a.mcpIds()));
        row.setKnowledgeIdsJson(codec.json(a.knowledgeIds()));
        row.setChildAgentIdsJson(codec.json(a.childAgentIds()));
        row.setEnvironmentJson(codec.json(a.environment()));
        if (a.id() == null) {
            row.setActiveReleaseId("");
            changed(agents.insert(row), ResponseMessage.Agent.AGENT_CREATE_FAILED);
        } else {
            AgentDefinitionDO old =
                    required(agents.selectById(a.id()), ResponseMessage.Agent.AGENT_NOT_FOUND);
            if (!old.getCode().equals(a.code()))
                throw new IceeBootException(ResponseMessage.Agent.AGENT_CODE_IMMUTABLE);
            row.setDraftRevision(revision + 1);
            if (agents.update(row, new LambdaUpdateWrapper<AgentDefinitionDO>()
                    .eq(AgentDefinitionDO::getId, a.id())
                    .eq(AgentDefinitionDO::getDraftRevision, revision)) != 1) {
                throw new IceeBootException(409, ResponseMessage.Agent.DRAFT_STALE);
            }
        }
        return row.getId();
    }

    @Override
    public void advanceDraftRevision(long id) {
        changed(agents.update(null, new LambdaUpdateWrapper<AgentDefinitionDO>()
                .eq(AgentDefinitionDO::getId, id).setSql("draft_revision = draft_revision + 1")),
                ResponseMessage.Agent.AGENT_NOT_FOUND);
    }

    /** 从草稿恢复能力、确认和检索规则，兼容未配置的旧记录。 */
    private AgentView view(AgentDefinitionDO r) {
        AgentSpec draft =
                new AgentSpec(
                        r.getId(),
                        r.getCode(),
                        r.getName(),
                        r.getDescription(),
                        r.getAvatar(),
                        r.getPrompt(),
                        r.getModelConfigId(),
                        r.getFallbackModelConfigId(),
                        r.getMaxRounds(),
                        Boolean.TRUE.equals(r.getEnabled()),
                        Boolean.TRUE.equals(r.getSandboxEnabled()),
                        r.getSandboxTemplateId(),
                        Boolean.TRUE.equals(r.getPlanMode()),
                        OutputFormat.valueOf(r.getOutputFormat()),
                        codec.map(r.getOutputSchemaJson(), Object.class),
                        codec.read(r.getGenerationJson(), Generation.class),
                        codec.list(r.getSkillIdsJson(), Long.class),
                        codec.list(r.getToolIdsJson(), Long.class),
                        codec.list(r.getMcpIdsJson(), Long.class),
                        codec.list(r.getKnowledgeIdsJson(), Long.class),
                        codec.list(r.getChildAgentIdsJson(), Long.class),
                        codec.map(r.getEnvironmentJson(), String.class),
                        Boolean.TRUE.equals(r.getAskHumanEnabled()),
                        codec.list(r.getConfirmToolsJson(), String.class),
                        codec.read(r.getRunLimitsJson(), AgentRunLimits.class),
                        codec.read(r.getKnowledgeSearchJson(), AgentKnowledgeSearch.class));
        return new AgentView(draft, r.getActiveReleaseId(), r.getActiveVersion(), r.getCallCount(),
                r.getTotalInputTokens(), r.getTotalOutputTokens(), r.getTotalCachedTokens(), r.getDraftRevision());
    }

    /** 智能体与事件绑定在同一事务内移除，历史通知不再发出。 */
    @Override
    @org.springframework.transaction.annotation.Transactional
    public void deleteAgent(long id) {
        agents.deleteById(id);
        agents.deleteEventBinding(id);
    }

    @Override
    public void lockAgent(long id) {
        required(agents.lockById(id), ResponseMessage.Agent.AGENT_NOT_FOUND);
    }
}
