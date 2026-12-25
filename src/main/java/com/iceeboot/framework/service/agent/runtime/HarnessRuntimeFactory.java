package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.enums.ResultCodeEnum;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.enums.agent.*;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.IAgentPersistenceService;
import com.iceeboot.framework.service.agent.IAgentKnowledgeDocumentService;
import com.iceeboot.framework.service.agent.IAgentInteractionService;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import com.iceeboot.framework.service.system.ISysUserService;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import io.agentscope.core.permission.*;
import io.agentscope.core.tool.*;
import io.agentscope.extensions.sandbox.e2b.*;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.IsolationScope;
import io.agentscope.harness.agent.sandbox.WorkspaceSpec;

import org.springframework.stereotype.Component;

import reactor.core.publisher.Mono;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** 参考 Swarm 的配置装配边界，业务数据不进入框架包，也不覆盖 SDK 内核类。 */
@Component
public class HarnessRuntimeFactory {
    private SessionSandboxPool sandboxes;
    private AgentRecallTools recallTools;
    private IAgentKnowledgeDocumentService knowledgeDocuments;
    private IAgentInteractionService interactions;

    /** 由容器绑定检索和人工协作入口，独立构造时保持历史运行时兼容。 */
    @org.springframework.beans.factory.annotation.Autowired
    void configureCapabilities(AgentRecallTools recallTools, IAgentKnowledgeDocumentService knowledgeDocuments,
            IAgentInteractionService interactions) {
        this.recallTools = recallTools;
        this.knowledgeDocuments = knowledgeDocuments;
        this.interactions = interactions;
    }

    /** 由容器注入共享登记服务，独立构造的运行时只按轮释放。 */
    @org.springframework.beans.factory.annotation.Autowired
    void configureSandboxes(SessionSandboxPool sandboxes) {
        this.sandboxes = sandboxes;
    }

    /** 续期本机活动实例并回收共享池中的过期实例。 */
    public void reapSandboxes() {
        if (sandboxes != null) sandboxes.reap();
    }

    private final RuntimeCache<List<Capability>, SnapshotSkillRepository> repositories =
            new RuntimeCache<>(64, Duration.ofMinutes(2));
    private final ContextFeedback feedback = new ContextFeedback();
    private final McpSessionPool mcpClients;
    private final AgentModelFactory models;
    private final AgentProperties properties;
    private final AgentSecrets secrets;
    private final IAgentPersistenceService store;
    private final ISysUserService users;
    private final com.iceeboot.framework.service.agent.IAgentConversationService conversations;

    /** 建立当前节点的运行资源，MCP 客户端由各个会话按需领取。 */
    public HarnessRuntimeFactory(
            AgentModelFactory models,
            AgentProperties properties,
            AgentSecrets secrets,
            IAgentPersistenceService store,
            ISysUserService users, com.iceeboot.framework.service.agent.IAgentConversationService conversations) {
        this.models = models;
        this.properties = properties;
        this.secrets = secrets;
        this.mcpClients = new McpSessionPool(secrets);
        this.store = store;
        this.users = users;
        this.conversations = conversations;
    }

    /** 主备模型各自保留工具约束和输出协议。 */
    private Model observedModel(Model primary, PublishedAgent agent, RunRecorder recorder, boolean compaction) {
        Generation generation = agent.agent().generation();
        ModelConfig fallback = agent.fallbackModel();
        if (fallback == null) return recorder.observe(primary, agent.model(), compaction, null);
        return recorder.observe(primary, agent.model(), compaction, (messages, tools, options) -> {
            Model backup = recorder.observe(models.create(fallback, generation), fallback, compaction, null);
            // Keep the harness tool/schema constraints, but use the backup provider's own options.
            GenerateOptions constraints = options == null ? null : GenerateOptions.builder()
                    .toolChoice(options.getToolChoice()).responseFormat(options.getResponseFormat()).build();
            return backup.stream(messages, tools, GenerateOptions.mergeOptions(constraints, models.options(fallback, generation)));
        });
    }

    /** 过期目录和空闲连接独立回收。 */
    public void reapMcpClients() {
        mcpClients.reap();
    }

    /** 节点退出时释放池内 MCP 连接。 */
    @jakarta.annotation.PreDestroy
    public void closeMcpClients() {
        mcpClients.close();
    }

    /** 按发布版本装配本轮运行时，调用者身份和工具隔离。 */
    public HarnessAgent create(
            PublishedAgent p,
            Caller caller,
            RunRecorder recorder,
            AtomicInteger budget,
            List<AutoCloseable> resources,
            String session) {
        Toolkit toolkit = new Toolkit();
        // 显式工具与已绑定 Skill 的关联工具均来自同一个不可变能力白名单。
        for (var c : p.capabilities()) {
            if (c.kind() == CapabilityKind.KNOWLEDGE && c.tool().kind() == ToolKind.LOCAL) {
                toolkit.registerAgentTool(new KnowledgeSearchTool(c, knowledgeDocuments));
                continue;
            }
            if (c.kind() == CapabilityKind.TOOL || c.kind() == CapabilityKind.KNOWLEDGE)
                toolkit.registerAgentTool(
                        new ConfiguredTool(
                                c,
                                caller,
                                properties,
                                secrets,
                                store,
                                users,
                                p.agent().sandboxEnabled(),
                                recorder::toolFailure));
        }
        mcpClients.register(p, caller, session, toolkit, recorder, resources);
        for (var child : p.children()) {
            // 每次成员调用创建独立 Harness 与账本，避免工具注册时提前构建或复用已结束的调用身份。
            toolkit.registerAgentTool(
                    new BoundSubagentTool(
                            child.agent().code(),
                            child.agent().description() == null
                                    ? child.agent().name()
                                    : child.agent().description(),
                            task ->
                                    Mono.defer(
                                            () -> {
                                                RunRecorder childRun =
                                                        recorder.child(child, caller);
                                                var input = List.<Msg>of(new UserMessage(task));
                                                childRun.start(input);
                                                return Mono.defer(
                                                                () -> {
                                                                    HarnessAgent childAgent =
                                                                            create(
                                                                                    child,
                                                                                    caller,
                                                                                    childRun,
                                                                                    budget,
                                                                                    resources,
                                                                                    childRun.id);
                                                                    resources.add(childAgent);
                                                                    RuntimeContext ctx =
                                                                            RuntimeContext.builder()
                                                                                    .userId(
                                                                                            caller
                                                                                                    .userId())
                                                                                    .sessionId(
                                                                                            childRun.id)
                                                                                    .runId(
                                                                                            childRun.id)
                                                                                    .build();
                                                                    AgentSessionLease lease =
                                                                            new AgentSessionLease(
                                                                                    childAgent,
                                                                                    ctx);
                                                                    childRun.trackSession(lease);
                                                                    resources.add(0, lease);
                                                                    Mono<Msg> call =
                                                                            child.agent()
                                                                                                    .outputFormat()
                                                                                            == OutputFormat
                                                                                                    .JSON_SCHEMA
                                                                                    ? childAgent
                                                                                            .call(
                                                                                                    input,
                                                                                                    new com
                                                                                                                    .fasterxml
                                                                                                                    .jackson
                                                                                                                    .databind
                                                                                                                    .ObjectMapper()
                                                                                                            .valueToTree(
                                                                                                                    child.agent()
                                                                                                                            .outputSchema()),
                                                                                                    ctx)
                                                                                    : childAgent
                                                                                            .call(
                                                                                                    input,
                                                                                                    ctx);
                                                                    return call.doFinally(
                                                                            signal -> {
                                                                                try {
                                                                                    childAgent
                                                                                            .close();
                                                                                } finally {
                                                                                    lease.close();
                                                                                    resources
                                                                                            .remove(
                                                                                                    lease);
                                                                                }
                                                                                resources.remove(
                                                                                        childAgent);
                                                                            });
                                                                })
                                                        .doOnError(childRun::fail);
                                            })));
        }
        boolean canAsk = p.agent().askHumanEnabled() && recorder.interactionDeadline() > 0 && interactions != null;
        if (canAsk || !p.agent().confirmTools().isEmpty()) {
            var gate = new HumanInteractionGate(interactions, p, caller, recorder,
                    recorder.interactionDeadline(), Set.copyOf(toolkit.getToolNames()));
            if (canAsk) toolkit.registerAgentTool(gate);
            recorder.requireConfirmation(gate);
        }
        // 先装配旧发布版的显式工具，再添加不冲突的只读召回工具。
        if (recorder.id.equals(recorder.rootId) && recallTools != null) {
            recallTools.register(toolkit, p, caller, session, recorder);
        }
        var permissions = PermissionContextState.builder().mode(PermissionMode.DONT_ASK);
        Set<String> allowed = new LinkedHashSet<>(toolkit.getToolNames());
        allowed.addAll(
                List.of(
                        "load_skill_through_path",
                        "reset_tools",
                        "reset_equipped_tools",
                        "generate_response"));
        if (p.agent().sandboxEnabled() && recorder.files()!=null) allowed.add("deliver_artifact");
        if (p.agent().sandboxEnabled())
            allowed.addAll(
                    List.of(
                            "execute",
                            "read_file",
                            "write_file",
                            "edit_file",
                            "list_files",
                            "glob_files",
                            "grep_files"));
        if (p.agent().planMode())
            allowed.addAll(List.of("plan_enter", "plan_write", "plan_exit", "todo_write"));
        for (String name : allowed)
            permissions.addAllowRule(
                    name,
                    new PermissionRule(name, "", PermissionBehavior.ALLOW, "published_binding"));
        String prompt = p.agent().prompt();
        if (canAsk) prompt += "\n仅在必须由用户补充信息或作出业务选择时调用 ask_human，不能虚构答复或索取凭据。";
        if(p.agent().sandboxEnabled() && recorder.files()!=null) prompt += recorder.files().hint();
        if (p.agent().outputFormat() == OutputFormat.JSON_SCHEMA)
            prompt += "\n最终结果必须是符合以下 JSON Schema 的纯 JSON：\n" + store.json(p.agent().outputSchema());
        Path workspacePath =
                Path.of(properties.getWorkspace(), p.agent().id().toString(), caller.userId(), session).toAbsolutePath().normalize();
        try {
            Files.createDirectories(workspacePath);
        } catch (java.io.IOException e) {
            throw new IceeBootException(
                    ResultCodeEnum.ERROR.getCode(),
                    ResponseMessage.Agent.EXECUTION_WORKSPACE_CREATE_FAILED,
                    e);
        }
        Model primary = models.create(p.model(), p.agent().generation());
        var builder =
                HarnessAgent.builder()
                        .name(p.agent().code())
                        .agentId(p.agent().id().toString())
                        .sessionLogStore(conversations.logStore(recorder))
                        .stateStore(conversations.stateStore(p.agent().id(), caller.userId(), session))
                        .sysPrompt(prompt)
                        .model(observedModel(primary, p, recorder, false))
                        .generateOptions(models.options(p.model(), p.agent().generation()))
                        .modelExecutionConfig(
                                ExecutionConfig.builder()
                                        .maxAttempts(1)
                                        .timeout(AgentModelFactory.REQUEST_TIMEOUT.multipliedBy(p.fallbackModel() == null ? 1 : 2))
                                        .build())
                        .toolkit(toolkit)
                        .permissionContext(permissions.build())
                        .maxIters(p.agent().maxRounds())
                        .workspace(workspacePath)
                        .disableDefaultWorkspaceSkills()
                        .disableDynamicSkills()
                        .disableDynamicSubagents()
                        .disableSubagents()
                        .disableToolsConfig()
                        .disableWorkspaceContext()
                        .disableAtPathExpansion()
                        .disableMemoryHooks()
                        .disableMemoryTools()
                        .disableWebTools()
                        .enableAgentTracingLog(false)
                        .middleware(recorder);
        var contextPolicy = properties.getContext();
        recorder.feedback(feedback);
        double observed = Math.max(feedback.ratio(p.model()), feedback.ratio(p.fallbackModel()));
        var limits = ContextBudget.calculate(p, contextPolicy).calibrated(observed);
        var compaction = io.agentscope.harness.agent.memory.compaction.CompactionConfig.builder()
                .triggerTokens(limits.trigger()).keepTokens(limits.keep()).keepMessages(10)
                .model(observedModel(primary, p, recorder, true))
                .flushBeforeCompact(false).build();
        var recovery = new ContextRecovery(compaction, limits.keep());
        builder.contextPolicy(limits.policy()).compaction(compaction).middleware(recovery);
        if (p.agent().sandboxEnabled()) {
            // 文件引用跨沙箱生命周期保留，数据库存储仍按三元组隔离并加密。
            builder.filesystemRoute(ToolResultFileStore.PATH,
                    new io.agentscope.harness.agent.filesystem.remote.RemoteFilesystem(
                            new ToolResultFileStore(conversations.stateStore(p.agent().id(),caller.userId(),session)),List.of("tool-results")));
            // 模型接收预览和可重新读取的文件地址；技能正文不能裁剪。
            Set<String> excluded = new HashSet<>(io.agentscope.harness.agent.memory.compaction.ToolResultEvictionConfig.DEFAULT_EXCLUDED_TOOLS);
            excluded.add("load_skill_through_path");
            builder.toolResultEviction(io.agentscope.harness.agent.memory.compaction.ToolResultEvictionConfig.builder()
                    .maxResultChars(contextPolicy.getMaxToolResultCharacters())
                    .previewChars(contextPolicy.getToolPreviewCharacters()).evictionPath(ToolResultFileStore.PATH)
                    .excludedToolNames(excluded).build());
        } else builder.disableToolResultEviction();
        // 失败后不自动重放未确认的工具调用，恢复操作由用户明确发起。
        builder.enablePendingToolRecovery(false);
        if(p.agent().sandboxEnabled() && recorder.files()!=null) builder.artifactDeliveryTarget(recorder.files().delivery(recorder));
        List<Capability> skills =
                p.capabilities().stream().filter(c -> c.kind() == CapabilityKind.SKILL).toList();
        if (!skills.isEmpty()) builder.skillRepository(repositories.get(skills, SnapshotSkillRepository::new));
        if (p.agent().planMode()) builder.enablePlanMode().enableTaskList();
        if (p.agent().sandboxEnabled()) {
            var e2b = properties.getE2b();
            if (e2b.getApiKey().isBlank()
                    || e2b.getApiBaseUrl().isBlank()
                    || e2b.getDomain().isBlank())
                throw new IceeBootException(
                        ResultCodeEnum.ERROR.getCode(),
                        ResponseMessage.Agent.SANDBOX_CONNECTION_NOT_CONFIGURED);
            Capability template =
                    p.capabilities().stream()
                            .filter(
                                    c ->
                                            c.kind() == CapabilityKind.SANDBOX
                                                    && Objects.equals(
                                                            c.id(), p.agent().sandboxTemplateId()))
                            .findFirst()
                            .orElseThrow(
                                    () ->
                                            new IceeBootException(
                                                    ResultCodeEnum.ERROR.getCode(),
                                                    ResponseMessage.Agent
                                                            .SANDBOX_RELEASE_TEMPLATE_MISSING));
            WorkspaceSpec workspace = new WorkspaceSpec();
            workspace.setRoot("/home/user/workspace");
            Map<String, String> env = new LinkedHashMap<>();
            if (p.agent().environment() != null)
                p.agent().environment().forEach((k, v) -> env.put(k, secrets.decrypt(v)));
            workspace.setEnvironment(env);
            Map<String, String> encryptedEnvironment = new TreeMap<>();
            if (p.agent().environment() != null) encryptedEnvironment.putAll(p.agent().environment());
            var key = new SessionSandboxPool.Key(caller.userId(), session, p.agent().id(),
                    p.releaseId(), template.sandbox().templateId(), encryptedEnvironment);
            var filesystem = new ReleasedE2bFilesystemSpec().observe(recorder, sandbox -> {
                if (recorder.files() != null) recorder.files().stage(sandbox, recorder);
            });
            filesystem.configure(sandboxes, key, template.sandbox(), properties.getExecutionTimeoutSeconds());
            resources.add(filesystem::release);
            E2bFilesystemSpec spec = filesystem.apiKey(e2b.getApiKey())
                            .apiBaseUrl(e2b.getApiBaseUrl())
                            .domain(e2b.getDomain())
                            .templateId(template.sandbox().templateId())
                            .workspaceRoot(workspace.getRoot())
                            .workspaceSpec(workspace)
                            .codec(E2bCodec.JSON)
                            .sandboxTimeoutSeconds(
                                    template.sandbox().timeoutSeconds() == null
                                            ? 600
                                            : template.sandbox().timeoutSeconds());
            spec.isolationScope(IsolationScope.SESSION);
            builder.filesystem(spec);
        } else builder.disableFilesystemTools().disableShellTool();
        var agent = builder.build();
        recovery.bind(agent);
        try {
            // 使用 SDK 原子会话更新接口，在执行和权限引擎创建前替换历史白名单。
            agent.getDelegate().replacePermissionContext(caller.userId(), session, permissions.build());
            return agent;
        } catch (RuntimeException failure) {
            try { agent.close(); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }
}
