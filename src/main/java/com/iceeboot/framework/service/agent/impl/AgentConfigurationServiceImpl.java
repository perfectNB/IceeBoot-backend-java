package com.iceeboot.framework.service.agent.impl;

import com.iceeboot.framework.service.agent.memory.MemorySettingsService;
import com.iceeboot.framework.service.agent.runtime.McpToolDirectory;
import com.iceeboot.framework.vo.agent.AgentMcpToolVO;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.enums.agent.*;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.*;
import com.iceeboot.framework.service.agent.IAgentPersistenceService;
import com.iceeboot.framework.service.agent.convert.AgentModelConverter;
import com.iceeboot.framework.service.agent.runtime.KnowledgeSearchTool;
import com.iceeboot.framework.service.agent.runtime.SchemaSupport;
import com.iceeboot.framework.service.agent.security.AgentSecrets;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;

@Service
public class AgentConfigurationServiceImpl implements IAgentConfigurationService {
    private final IAgentPersistenceService store;
    private final AgentSecrets secrets;

    private final MemorySettingsService memory;
    private final IAgentKnowledgeDocumentService knowledgeDocuments;

    /** 注入本地库服务，发布和预检时核对文档归属。 */
    public AgentConfigurationServiceImpl(IAgentPersistenceService store, AgentSecrets secrets,
            MemorySettingsService memory, IAgentKnowledgeDocumentService knowledgeDocuments) {
        this.knowledgeDocuments = knowledgeDocuments;
        this.memory = memory;
        this.store = store;
        this.secrets = secrets;
    }

    @Override
    public List<ModelConfig> models() {
        return store.models().stream().map(this::mask).toList();
    }

    /** 保存模型及视觉配置，保留原有密钥合并规则。 */
    @Override
    public ModelConfig saveModel(ModelConfig m) {
        endpoint(m.baseUrl());
        require((m.inputPricePerMillion() == null) == (m.outputPricePerMillion() == null),
                ResponseMessage.Agent.MODEL_PRICE_PAIR_REQUIRED);
        if (m.provider() == Provider.CLAUDE && m.protocol() != Protocol.ANTHROPIC
                || m.provider() == Provider.GEMINI && m.protocol() != Protocol.GEMINI)
            throw new IceeBootException(ResponseMessage.Agent.MODEL_PROVIDER_PROTOCOL_MISMATCH);
        if (m.provider() != Provider.CLAUDE
                && m.provider() != Provider.GEMINI
                && m.protocol() != Protocol.OPENAI_CHAT
                && m.protocol() != Protocol.OPENAI_RESPONSES)
            throw new IceeBootException(ResponseMessage.Agent.MODEL_OPENAI_PROTOCOL_REQUIRED);
        if (m.provider() != Provider.GPT && m.protocol() == Protocol.OPENAI_RESPONSES)
            throw new IceeBootException(ResponseMessage.Agent.MODEL_RESPONSES_PROVIDER_UNSUPPORTED);
        generation(m.generation());
        String previous = m.id() == null ? null : store.model(m.id()).apiKey();
        var saved =
                new ModelConfig(
                        m.id(),
                        m.name(),
                        m.provider(),
                        m.protocol(),
                        m.baseUrl(),
                        secrets.merge(m.apiKey(), previous),
                        m.model(),
                        m.contextWindow(),
                        m.enabled(),
                        m.generation(), m.inputPricePerMillion(), m.outputPricePerMillion(), m.visionEnabled());
        if (saved.apiKey() == null || saved.apiKey().isEmpty())
            throw new IceeBootException(ResponseMessage.Agent.MODEL_API_KEY_REQUIRED);
        return mask(AgentModelConverter.withId(saved, store.saveModel(saved)));
    }

    @Override
    public List<Capability> capabilities() {
        return store.capabilities().stream().map(this::mask).toList();
    }

    @Override
    public List<Capability> capabilities(CapabilityKind kind) {
        return store.capabilities(kind).stream().map(this::mask).toList();
    }

    @Override
    public Capability capability(long id) {
        return mask(store.capability(id));
    }

    /** 只测试编辑态表单，禁止跨类型、跨地址借用已保存的请求头。 */
    @Override
    public List<AgentMcpToolVO> discoverMcp(Long id, String url, Map<String, String> headers) {
        endpoint(url);
        McpConfig original = null;
        if (id != null) {
            Capability old = store.capability(id);
            require(old.kind() == CapabilityKind.MCP, ResponseMessage.Agent.RESOURCE_TYPE_MISMATCH);
            original = old.mcp();
        }
        return McpToolDirectory.discover(new McpConfig(url, mcpHeaders(url, headers, original), List.of()), secrets);
    }

    /** 旧占位符只能用于原服务原字段，地址变更必须显式提交新值。 */
    private Map<String, String> mcpHeaders(String url, Map<String, String> headers, McpConfig original) {
        if (headers == null) return Map.of();
        Map<String, String> previous = Map.of();
        if (original != null && original.url().equals(url) && original.headers() != null) previous = original.headers();
        for (var entry : headers.entrySet()) {
            var name = entry.getKey();
            var value = entry.getValue();
            require(name != null && !name.isBlank() && value != null && !value.contains("\r") && !value.contains("\n"),
                    ResponseMessage.Agent.HEADER_OR_ENVIRONMENT_KEY_INVALID);
            if (AgentSecrets.MASK.equals(value)) require(previous.containsKey(name), ResponseMessage.Agent.MCP_HEADER_REENTER);
        }
        return protect(headers, previous);
    }

    /** 按能力类型验证配置，本地文档检索只接受服务端定义的只读工具参数。 */
    @Override
    public Capability saveCapability(Capability c) {
        if (c.kind() == CapabilityKind.TOOL || c.kind() == CapabilityKind.KNOWLEDGE) {
            require(
                    !c.code().startsWith("agent_")
                            && !Set.of(
                                            "execute",
                                            "read_file",
                                            "write_file",
                                            "edit_file",
                                            "glob",
                                            "grep",
                                            "list_files",
                                            "glob_files",
                                            "grep_files",
                                            "load_skill_through_path",
                                            "reset_tools",
                                            "generate_response",
                                            "wait_async_results",
                                            "plan_enter",
                                            "plan_write",
                                            "plan_exit",
                                            "todo_write", "deliver_artifact",
                                            "ask_human", "recall_history", "agent_memory_search", "view_image")
                                    .contains(c.code()),
                    ResponseMessage.Agent.TOOL_CODE_RESERVED);
        }
        Capability old = c.id() == null ? null : store.capability(c.id());
        if (old != null && (old.kind() != c.kind() || !old.code().equals(c.code())))
            throw new IceeBootException(ResponseMessage.Agent.CAPABILITY_IDENTITY_IMMUTABLE);
        SkillConfig skill = c.skill();
        ToolConfig tool = c.tool();
        McpConfig mcp = c.mcp();
        SandboxConfig sandbox = c.sandbox();
        switch (c.kind()) {
            case SKILL -> {
                require(
                        skill != null && skill.content() != null && !skill.content().isBlank(),
                        ResponseMessage.Agent.SKILL_CONTENT_REQUIRED);
                require(
                        skill.content().length() <= 100000,
                        ResponseMessage.Agent.SKILL_CONTENT_TOO_LONG);
                if (skill.resources() != null) {
                    require(
                            skill.resources().size() <= SkillConfig.MAX_RESOURCES,
                            ResponseMessage.Agent.SKILL_RESOURCES_TOO_MANY);
                    require(
                            skill.resources().values().stream()
                                            .filter(Objects::nonNull)
                                            .mapToLong(value -> value.getBytes(StandardCharsets.UTF_8).length)
                                            .sum()
                                    <= SkillConfig.MAX_TOTAL_RESOURCE_BYTES,
                            ResponseMessage.Agent.SKILL_RESOURCES_TOO_LARGE);
                    for (var e : skill.resources().entrySet()) {
                        resourcePath(e.getKey());
                        require(
                                e.getValue() != null && e.getValue().length() <= SkillConfig.MAX_RESOURCE_CHARACTERS,
                                ResponseMessage.Agent.SKILL_RESOURCE_CONTENT_TOO_LONG);
                    }
                }
                for (Long id : list(skill.toolIds()))
                    require(
                            store.capability(id).kind() == CapabilityKind.TOOL,
                            ResponseMessage.Agent.SKILL_TOOL_BINDING_INVALID);
                tool = null;
                mcp = null;
                sandbox = null;
            }
            case TOOL, KNOWLEDGE -> {
                require(
                        tool != null && tool.kind() != null,
                        ResponseMessage.Agent.TOOL_EXECUTION_CONFIG_REQUIRED);
                if (c.kind() == CapabilityKind.KNOWLEDGE && old != null) {
                    require(old.tool().kind() == tool.kind(), ResponseMessage.Agent.KNOWLEDGE_KIND_IMMUTABLE);
                }
                if (tool.kind() == ToolKind.LOCAL) {
                    require(c.kind() == CapabilityKind.KNOWLEDGE, ResponseMessage.Agent.KNOWLEDGE_LOCAL_REQUIRED);
                    tool = new ToolConfig(ToolKind.LOCAL, "", "", Map.of(), KnowledgeSearchTool.INPUT_SCHEMA,
                            null, false, null);
                    skill = null;
                    mcp = null;
                    sandbox = null;
                    break;
                }
                require(
                        tool.inputSchema() != null
                                && "object".equals(tool.inputSchema().get("type")),
                        ResponseMessage.Agent.TOOL_INPUT_SCHEMA_OBJECT_REQUIRED);
                SchemaSupport.checkSchema(tool.inputSchema());
                if (c.kind() == CapabilityKind.KNOWLEDGE)
                    require(
                            tool.kind() == ToolKind.HTTP,
                            ResponseMessage.Agent.KNOWLEDGE_HTTP_REQUIRED);
                if (tool.kind() == ToolKind.SCRIPT) {
                    require(
                            tool.script() != null
                                    && !tool.script().isBlank()
                                    && tool.script().length() <= 100000,
                            ResponseMessage.Agent.TOOL_SCRIPT_REQUIRED);
                } else if (tool.projectApi()) {
                    require(
                            tool.url() != null
                                    && tool.url().startsWith("/")
                                    && !tool.url().startsWith("//")
                                    && !tool.url().contains("..")
                                    && !tool.url().contains("\\"),
                            ResponseMessage.Agent.TOOL_PROJECT_PATH_INVALID);
                    require(
                            tool.permissionCode() != null && !tool.permissionCode().isBlank(),
                            ResponseMessage.Agent.TOOL_PROJECT_PERMISSION_REQUIRED);
                } else endpoint(tool.url());
                if (tool.kind() == ToolKind.HTTP)
                    require(
                            tool.method() != null
                                    && Set.of("GET", "POST", "PUT", "PATCH", "DELETE")
                                            .contains(tool.method()),
                            ResponseMessage.Agent.TOOL_HTTP_METHOD_UNSUPPORTED);
                tool =
                        new ToolConfig(
                                tool.kind(),
                                tool.url(),
                                tool.method(),
                                protect(
                                        tool.headers(),
                                        old == null || old.tool() == null
                                                ? null
                                                : old.tool().headers()),
                                tool.inputSchema(),
                                tool.script(),
                                tool.projectApi(),
                                tool.permissionCode());
                skill = null;
                mcp = null;
                sandbox = null;
            }
            case MCP -> {
                require(mcp != null, ResponseMessage.Agent.MCP_CONFIG_REQUIRED);
                endpoint(mcp.url());
                var tools = mcp.allowedTools();
                require(tools != null && !tools.isEmpty(), ResponseMessage.Agent.MCP_ALLOWED_TOOLS_REQUIRED);
                var selected = new HashSet<String>();
                for (String name : tools) {
                    require(name != null && !name.isBlank() && !"*".equals(name) && selected.add(name),
                            ResponseMessage.Agent.MCP_ALLOWED_TOOLS_REQUIRED);
                }
                McpConfig previous = null;
                if (old != null) previous = old.mcp();
                var headers = mcpHeaders(mcp.url(), mcp.headers(), previous);
                var signatures = mcp.toolSignatures();
                if (!signatures.isEmpty() || previous != null && !previous.toolSignatures().isEmpty()) {
                    require(signatures.keySet().equals(selected), ResponseMessage.Agent.MCP_SIGNATURE_REQUIRED);
                    for (String signature : signatures.values()) {
                        require(signature != null && signature.matches("[a-f0-9]{64}"), ResponseMessage.Agent.MCP_SIGNATURE_REQUIRED);
                    }
                }
                mcp = new McpConfig(mcp.url(), headers, tools, signatures);
                skill = null;
                tool = null;
                sandbox = null;
            }
            case SANDBOX -> {
                require(
                        sandbox != null
                                && sandbox.templateId() != null
                                && !sandbox.templateId().isBlank(),
                        ResponseMessage.Agent.SANDBOX_TEMPLATE_REQUIRED);
                skill = null;
                tool = null;
                mcp = null;
            }
        }
        Capability saved =
                new Capability(
                        c.id(),
                        c.kind(),
                        c.code(),
                        c.name(),
                        c.description(),
                        c.enabled(),
                        skill,
                        tool,
                        mcp,
                        sandbox);
        long savedId = store.saveCapability(saved);
        if (saved.kind() == CapabilityKind.SKILL) return store.capability(savedId);
        return mask(AgentModelConverter.withId(saved, savedId));
    }

    @Override
    public List<AgentView> agents() {
        return store.agents().stream().map(this::mask).toList();
    }

    @Override
    public AgentView agent(long id) {
        return mask(store.agent(id));
    }

    /** 保存前检查人工确认配置，实际工具名称在发布时核对。 */
    @Override
    public AgentView saveAgent(AgentSpec a) {
        var limits = a.runLimits();
        if (limits != null) {
            if (Boolean.TRUE.equals(limits.requirePlan())) require(a.planMode(), ResponseMessage.Agent.CHECK_PLAN_CONFIG);
            if (Boolean.TRUE.equals(limits.requireCitation())) require(a.knowledgeSearch() != null, ResponseMessage.Agent.CHECK_PLAN_CONFIG);
            if (limits.requiredFiles() != null && !limits.requiredFiles().isEmpty()) {
                require(a.sandboxEnabled(), ResponseMessage.Agent.CHECK_PLAN_CONFIG);
            }
            if (limits.reviewCriteria() != null && !limits.reviewCriteria().isBlank()) {
                require(a.outputFormat() != OutputFormat.JSON_SCHEMA, ResponseMessage.Agent.CHECK_PLAN_CONFIG);
            }
        }
        if (limits != null && limits.repeatWarn() != null && limits.repeatStop() != null
                && limits.repeatWarn() > 0 && limits.repeatStop() > 0) {
            require(limits.repeatWarn() < limits.repeatStop(), ResponseMessage.Agent.REPEAT_THRESHOLDS_INVALID);
        }
        for (String name : a.confirmTools()) {
            require(!name.isBlank() && name.length() <= 256, ResponseMessage.Agent.CONFIRM_TOOLS_INVALID);
        }
        AgentSpec old = a.id() == null ? null : store.agent(a.id()).draft();
        if (old != null && !old.code().equals(a.code()))
            throw new IceeBootException(ResponseMessage.Agent.AGENT_CODE_IMMUTABLE);
        generation(a.generation());
        if (a.fallbackModelConfigId() != null) fallback(a, store.model(a.modelConfigId()));
        if (a.environment() != null)
            for (String key : a.environment().keySet())
                require(
                        key.matches("[a-zA-Z_][a-zA-Z0-9_]*"),
                        ResponseMessage.Agent.AGENT_ENVIRONMENT_KEY_INVALID);
        if (a.outputFormat() == OutputFormat.JSON_SCHEMA)
            require(
                    a.outputSchema() != null && "object".equals(a.outputSchema().get("type")),
                    ResponseMessage.Agent.AGENT_OUTPUT_SCHEMA_REQUIRED);
        SchemaSupport.checkSchema(a.outputSchema());
        AgentSpec saved =
                environment(a, protect(a.environment(), old == null ? null : old.environment()));
        long id = store.saveAgent(saved);
        return agent(id);
    }

    @Transactional
    @Override
    public ReleaseView publish(long id, String user) {
        store.lockAgent(id);
        PublishedAgent preview = preview(id);
        String releaseId = UUID.randomUUID().toString();
        PublishedAgent published = new PublishedAgent(releaseId,store.nextVersion(id),preview.agent(),
                preview.model(),preview.capabilities(),preview.children(), memory.releaseRules(id), preview.fallbackModel());
        store.publish(published,user);
        return store.releases(id).stream().filter(r -> r.id().equals(releaseId)).findFirst().orElseThrow();
    }

    @Transactional
    @Override
    public ReleaseView rollback(long id,String releaseId,String user) {
        store.lockAgent(id);
        PublishedAgent previous = store.release(releaseId);
        require(Objects.equals(previous.agent().id(),id),ResponseMessage.Agent.RELEASE_AGENT_MISMATCH);
        String nextId = UUID.randomUUID().toString();
        store.publish(new PublishedAgent(nextId,store.nextVersion(id),previous.agent(),previous.model(),
                previous.capabilities(),previous.children(),previous.memoryRules(), previous.fallbackModel()),user);
        return store.releases(id).stream().filter(r -> r.id().equals(nextId)).findFirst().orElseThrow();
    }

    /** 基于锁定的正式版本只替换选中项，草稿、子版本、模型密钥和记忆规则保持原值。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public ReleaseView publishChange(long id, String expectedReleaseId, Capability skill, Long modelId, String user) {
        require((skill == null) != (modelId == null), ResponseMessage.Agent.REQUEST_INVALID);
        store.lockAgent(id);
        String active = store.agent(id).activeReleaseId();
        require(active != null && !active.isBlank(), ResponseMessage.Agent.AGENT_NOT_PUBLISHED);
        require(active.equals(expectedReleaseId), ResponseMessage.Agent.RELEASE_STALE);
        PublishedAgent previous = store.release(active);
        require(Objects.equals(previous.agent().id(), id), ResponseMessage.Agent.RELEASE_AGENT_MISMATCH);
        AgentSpec spec = previous.agent();
        ModelConfig primary = previous.model();
        var capabilities = previous.capabilities();
        if (skill != null) {
            capabilities = replaceSkill(previous, skill);
        } else {
            primary = store.model(modelId);
            require(primary.enabled(), ResponseMessage.Agent.MODEL_DISABLED);
            require(!primary.equals(previous.model()), ResponseMessage.Agent.RELEASE_UNCHANGED);
            if (previous.fallbackModel() != null) validateFallback(primary, previous.fallbackModel());
            spec = spec.withModelConfigId(modelId);
        }
        String nextId = UUID.randomUUID().toString();
        var next = new PublishedAgent(nextId, store.nextVersion(id), spec, primary, capabilities, previous.children(),
                previous.memoryRules(), previous.fallbackModel());
        validateTree(next, new HashSet<>(), 0);
        validateReleasedBindings(next);
        if (spec.runLimits() != null && spec.runLimits().limitsCost()) requirePrices(next);
        store.publish(next, user);
        return store.releases(id).stream().filter(version -> version.id().equals(nextId)).findFirst().orElseThrow();
    }

    /** 不允许单项发布扩大工具授权，解绑后移除不再被任何技能或直接授权使用的工具。 */
    private List<Capability> replaceSkill(PublishedAgent previous, Capability skill) {
        require(skill.kind() == CapabilityKind.SKILL && skill.enabled()
                && list(previous.agent().skillIds()).contains(skill.id()), ResponseMessage.Agent.RELEASE_SKILL_NOT_BOUND);
        var retained = new LinkedHashMap<Long, Capability>();
        var tools = new HashSet<>(list(previous.agent().toolIds()));
        for (var item : previous.capabilities()) {
            if (skill.id().equals(item.id())) {
                require(item.kind() == CapabilityKind.SKILL && item.code().equals(skill.code()),
                        ResponseMessage.Agent.CAPABILITY_IDENTITY_IMMUTABLE);
                require(!item.equals(skill), ResponseMessage.Agent.RELEASE_UNCHANGED);
                item = skill;
            }
            retained.put(item.id(), item);
            if (item.kind() == CapabilityKind.SKILL) tools.addAll(list(item.skill().toolIds()));
        }
        require(retained.containsKey(skill.id()), ResponseMessage.Agent.RELEASE_SKILL_NOT_BOUND);
        for (Long toolId : tools) {
            Capability bound = retained.get(toolId);
            require(bound != null && bound.kind() == CapabilityKind.TOOL, ResponseMessage.Agent.RELEASE_SKILL_EXTRA_TOOL);
        }
        retained.values().removeIf(item -> item.kind() == CapabilityKind.TOOL && !tools.contains(item.id()));
        return List.copyOf(retained.values());
    }

    /** 复核依赖当前仍然允许使用。配置正文、凭据、工具签名及子智能体沿用原快照。 */
    private void validateReleasedBindings(PublishedAgent release) {
        require(store.model(release.model().id()).enabled(), ResponseMessage.Agent.MODEL_DISABLED);
        if (release.fallbackModel() != null) {
            require(store.model(release.fallbackModel().id()).enabled(), ResponseMessage.Agent.MODEL_DISABLED);
        }
        for (var item : release.capabilities()) {
            Capability current = store.capability(item.id());
            require(current.enabled() && item.enabled() && item.kind() == current.kind() && item.code().equals(current.code()),
                    ResponseMessage.Agent.CAPABILITY_BINDING_INVALID.formatted(item.code()));
            if (item.kind() == CapabilityKind.MCP) McpToolDirectory.check(item.code(), item.mcp(), secrets);
            if (item.tool() != null && item.tool().kind() == ToolKind.SCRIPT) {
                require(release.agent().sandboxEnabled(), ResponseMessage.Agent.TOOL_SCRIPT_REQUIRES_SANDBOX);
            }
        }
        if (release.agent().knowledgeSearch() != null) {
            validateKnowledge(release.agent().knowledgeSearch(), release.capabilities());
        }
        validateConfirmations(release.agent(), release.capabilities(), release.children(), release.model());
        for (var child : release.children()) {
            require(store.agent(child.agent().id()).draft().enabled(), ResponseMessage.Agent.AGENT_CHILD_DISABLED);
            validateReleasedBindings(child);
        }
    }

    /** 按完整发布快照验证可引用的工具，包含技能附带工具与子智能体。 */
    @Override
    public PublishedAgent preview(long id) {
        AgentSpec a = store.agent(id).draft();
        SchemaSupport.checkSchema(a.outputSchema());
        ModelConfig model = store.model(a.modelConfigId());
        require(model.enabled(), ResponseMessage.Agent.MODEL_DISABLED);
        LinkedHashMap<Long, Capability> capabilities = new LinkedHashMap<>();
        bind(capabilities, a.skillIds(), CapabilityKind.SKILL);
        bind(capabilities, a.toolIds(), CapabilityKind.TOOL);
        bind(capabilities, a.mcpIds(), CapabilityKind.MCP);
        bind(capabilities, a.knowledgeIds(), CapabilityKind.KNOWLEDGE);
        // Skill 关联工具属于发布快照的一部分，绝不在调用期查询数据库增加能力。
        for (Capability c : List.copyOf(capabilities.values()))
            if (c.kind() == CapabilityKind.SKILL)
                bind(capabilities, c.skill().toolIds(), CapabilityKind.TOOL);
        for (var capability : capabilities.values()) {
            if (capability.kind() == CapabilityKind.TOOL || capability.kind() == CapabilityKind.KNOWLEDGE) {
                require(!Set.of("ask_human", "recall_history", "agent_memory_search", "view_image").contains(capability.code()),
                        ResponseMessage.Agent.TOOL_CODE_RESERVED);
            }
        }
        if (a.knowledgeSearch() != null) validateKnowledge(a.knowledgeSearch(), capabilities.values());
        if (a.sandboxEnabled()) {
            require(
                    a.sandboxTemplateId() != null,
                    ResponseMessage.Agent.SANDBOX_TEMPLATE_NOT_SELECTED);
            bind(capabilities, List.of(a.sandboxTemplateId()), CapabilityKind.SANDBOX);
        }
        if (!a.sandboxEnabled())
            for (Capability c : capabilities.values())
                require(
                        c.tool() == null || c.tool().kind() != ToolKind.SCRIPT,
                        ResponseMessage.Agent.TOOL_SCRIPT_REQUIRES_SANDBOX);
        List<PublishedAgent> children = new ArrayList<>();
        for (Long child : list(a.childAgentIds())) {
            require(child != id, ResponseMessage.Agent.AGENT_CHILD_SELF_REFERENCE);
            AgentView v = store.agent(child);
            require(v.draft().enabled(), ResponseMessage.Agent.AGENT_CHILD_DISABLED);
            PublishedAgent p = store.release(v.activeReleaseId());
            require(!"memory_search".equals(p.agent().code()), ResponseMessage.Agent.TOOL_CODE_RESERVED);
            validateTree(p, new HashSet<>(Set.of(a.code())), 1);
            children.add(p);
        }
        validateConfirmations(a, capabilities.values(), children, model);
        for (var capability : capabilities.values()) {
            if (capability.kind() == CapabilityKind.MCP) {
                McpToolDirectory.check(capability.code(), capability.mcp(), secrets);
            }
        }
        var preview = new PublishedAgent("", 0, a, model, List.copyOf(capabilities.values()),
                List.copyOf(children), List.of(), fallback(a, model));
        if (a.runLimits() != null && a.runLimits().limitsCost()) requirePrices(preview);
        return preview;
    }

    /** 发布前核对所有受限文档，不能将缺失的范围退回整库或绕过原工具确认策略。 */
    private void validateKnowledge(AgentKnowledgeSearch search, Collection<Capability> capabilities) {
        var local = new HashSet<Long>();
        for (var capability : capabilities) {
            if (capability.kind() == CapabilityKind.KNOWLEDGE && capability.tool().kind() == ToolKind.LOCAL) {
                local.add(capability.id());
            } else if (capability.kind() == CapabilityKind.TOOL || capability.kind() == CapabilityKind.KNOWLEDGE) {
                require(!KnowledgeSearchTool.UNIFIED_NAME.equals(capability.code()), ResponseMessage.Agent.TOOL_CODE_RESERVED);
            }
        }
        require(!local.isEmpty() && local.containsAll(search.documentIds().keySet()), ResponseMessage.Agent.KNOWLEDGE_SCOPE_INVALID);
        for (var scope : search.documentIds().entrySet()) {
            var available = new HashSet<Long>();
            for (var item : knowledgeDocuments.list(scope.getKey())) available.add(item.id());
            require(available.containsAll(scope.getValue()), ResponseMessage.Agent.KNOWLEDGE_SCOPE_INVALID);
        }
    }

    /** 根任务预算涵盖所有子智能体和兜底模型，发布时就应发现缺失单价。 */
    private void requirePrices(PublishedAgent agent) {
        require(agent.model().inputPricePerMillion() != null && agent.model().outputPricePerMillion() != null,
                ResponseMessage.Agent.LIMIT_PRICE_REQUIRED);
        if (agent.fallbackModel() != null) {
            require(agent.fallbackModel().inputPricePerMillion() != null
                    && agent.fallbackModel().outputPricePerMillion() != null, ResponseMessage.Agent.LIMIT_PRICE_REQUIRED);
        }
        for (var child : agent.children()) requirePrices(child);
    }

    /** 拒绝拼错或已解绑的确认规则，防止发布后实际执行绕过预期。 */
    private void validateConfirmations(AgentSpec spec, Collection<Capability> capabilities, List<PublishedAgent> children, ModelConfig model) {
        if (spec.confirmTools().isEmpty()) return;
        Set<String> names = new HashSet<>(Set.of("*"));
        for (var capability : capabilities) {
            if (capability.kind() == CapabilityKind.TOOL || capability.kind() == CapabilityKind.KNOWLEDGE) {
                if (spec.knowledgeSearch() != null && capability.kind() == CapabilityKind.KNOWLEDGE
                        && capability.tool().kind() == ToolKind.LOCAL) {
                    names.add(KnowledgeSearchTool.UNIFIED_NAME);
                } else {
                    names.add(capability.code());
                }
            }
            if (capability.kind() == CapabilityKind.MCP) {
                for (String tool : capability.mcp().allowedTools()) names.add(capability.code() + "__" + tool);
            }
        }
        for (var child : children) names.add("agent_" + child.agent().code());
        if (spec.sandboxEnabled()) {
            names.addAll(List.of("execute", "read_file", "write_file", "edit_file", "list_files", "glob_files", "grep_files",
                    "deliver_artifact"));
            if (model.visionEnabled()) names.add("view_image");
        }
        require(names.containsAll(spec.confirmTools()), ResponseMessage.Agent.CONFIRM_TOOLS_INVALID);
    }

    /** 完整发布从草稿指定的连接加载备用模型。 */
    private ModelConfig fallback(AgentSpec spec, ModelConfig primary) {
        if (spec.fallbackModelConfigId() == null) return null;
        var fallback = store.model(spec.fallbackModelConfigId());
        validateFallback(primary, fallback);
        return fallback;
    }

    /** 完整发布和只切换主模型都不得让主备指向同一模型。 */
    private void validateFallback(ModelConfig primary, ModelConfig fallback) {
        require(!Objects.equals(primary.id(), fallback.id())
                        && !(primary.provider() == fallback.provider() && primary.model().trim().equalsIgnoreCase(fallback.model().trim())),
                ResponseMessage.Agent.MODEL_FALLBACK_DUPLICATE);
        require(fallback.enabled(), ResponseMessage.Agent.MODEL_DISABLED);
    }

    private void validateTree(PublishedAgent p, Set<String> path, int depth) {
        require(depth <= 5, ResponseMessage.Agent.AGENT_CHILD_DEPTH_EXCEEDED);
        require(p.agent().enabled(), ResponseMessage.Agent.AGENT_CHILD_RELEASE_DISABLED);
        require(path.add(p.agent().code()), ResponseMessage.Agent.AGENT_CHILD_CYCLE);
        SchemaSupport.checkSchema(p.agent().outputSchema());
        for (Capability capability : p.capabilities())
            if (capability.tool() != null)
                SchemaSupport.checkSchema(capability.tool().inputSchema());
        for (var c : p.children()) validateTree(c, new HashSet<>(path), depth + 1);
    }

    private void bind(Map<Long, Capability> out, List<Long> ids, CapabilityKind kind) {
        for (Long id : list(ids)) {
            Capability c = store.capability(id);
            require(
                    c.kind() == kind && c.enabled(),
                    ResponseMessage.Agent.CAPABILITY_BINDING_INVALID.formatted(c.code()));
            if (c.tool() != null) SchemaSupport.checkSchema(c.tool().inputSchema());
            out.put(id, c);
        }
    }

    private void generation(Generation g) {
        if (g == null) return;
        if (g.extra() != null) {
            Set<String> reserved =
                    Set.of(
                            "model",
                            "messages",
                            "tools",
                            "tool_choice",
                            "stream",
                            "api_key",
                            "base_url",
                            "response_format");
            require(
                    Collections.disjoint(g.extra().keySet(), reserved),
                    ResponseMessage.Agent.GENERATION_RESERVED_PARAMETER);
        }
    }

    public static void endpoint(String value) {
        try {
            URI u = URI.create(value);
            require(
                    Set.of("https", "http").contains(u.getScheme())
                            && u.getHost() != null
                            && u.getUserInfo() == null
                            && u.getFragment() == null,
                    ResponseMessage.Agent.ENDPOINT_INVALID);
        } catch (IceeBootException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IceeBootException(ResponseMessage.Agent.ENDPOINT_INVALID, e);
        }
    }

    public static void resourcePath(String path) {
        require(
                path != null
                        && !path.isBlank()
                        && !path.contains("\\")
                        && !path.contains("\u0000")
                        && !Path.of(path).isAbsolute()
                        && !Arrays.asList(path.split("/")).contains("..")
                        && !path.equals("SKILL.md"),
                ResponseMessage.Agent.SKILL_RESOURCE_PATH_INVALID);
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IceeBootException(message);
    }

    private static List<Long> list(List<Long> value) {
        return value == null ? List.of() : value.stream().distinct().toList();
    }

    private Map<String, String> protect(Map<String, String> values, Map<String, String> old) {
        if (values == null) return Map.of();
        Map<String, String> out = new LinkedHashMap<>();
        values.forEach(
                (k, v) -> {
                    require(
                            k != null && !k.isBlank() && !k.contains("\n") && !k.contains("\r"),
                            ResponseMessage.Agent.HEADER_OR_ENVIRONMENT_KEY_INVALID);
                    String secret = secrets.merge(v, old == null ? null : old.get(k));
                    if (secret != null) out.put(k, secret);
                });
        return out;
    }

    private Map<String, String> mask(Map<String, String> values) {
        if (values == null) return Map.of();
        Map<String, String> out = new LinkedHashMap<>();
        values.forEach((k, v) -> out.put(k, secrets.mask(v)));
        return out;
    }

    /** 只隐藏密钥并保留可公开的模型能力。 */
    private ModelConfig mask(ModelConfig m) {
        return new ModelConfig(
                m.id(),
                m.name(),
                m.provider(),
                m.protocol(),
                m.baseUrl(),
                secrets.mask(m.apiKey()),
                m.model(),
                m.contextWindow(),
                m.enabled(),
                m.generation(), m.inputPricePerMillion(), m.outputPricePerMillion(), m.visionEnabled());
    }

    /** 隐藏工具认证参数，保留可公开的 MCP 签名用于编辑。 */
    private Capability mask(Capability c) {
        ToolConfig t = c.tool();
        McpConfig m = c.mcp();
        McpConfig maskedMcp = null;
        if (m != null) {
            maskedMcp = new McpConfig(m.url(), mask(m.headers()), m.allowedTools(), m.toolSignatures());
        }
        return new Capability(
                c.id(),
                c.kind(),
                c.code(),
                c.name(),
                c.description(),
                c.enabled(),
                c.skill(),
                t == null
                        ? null
                        : new ToolConfig(
                                t.kind(),
                                t.url(),
                                t.method(),
                                mask(t.headers()),
                                t.inputSchema(),
                                t.script(),
                                t.projectApi(),
                                t.permissionCode()),
                maskedMcp,
                c.sandbox());
    }

    private AgentView mask(AgentView v) {
        return new AgentView(
                environment(v.draft(), mask(v.draft().environment())),
                v.activeReleaseId(),
                v.activeVersion(),
                v.callCount(), v.totalInputTokens(), v.totalOutputTokens(), v.totalCachedTokens());
    }

    /** 仅替换环境变量，保留完整的交互和检索策略。 */
    private static AgentSpec environment(AgentSpec a, Map<String, String> env) {
        return new AgentSpec(
                a.id(),
                a.code(),
                a.name(),
                a.description(),
                a.avatar(),
                a.prompt(),
                a.modelConfigId(),
                a.fallbackModelConfigId(),
                a.maxRounds(),
                a.enabled(),
                a.sandboxEnabled(),
                a.sandboxTemplateId(),
                a.planMode(),
                a.outputFormat(),
                a.outputSchema(),
                a.generation(),
                a.skillIds(),
                a.toolIds(),
                a.mcpIds(),
                a.knowledgeIds(),
                a.childAgentIds(),
                env,
                a.askHumanEnabled(),
                a.confirmTools(),
                a.runLimits(),
                a.knowledgeSearch());
    }
}
