package com.iceeboot.framework.service.agent.sandbox;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.enums.agent.CapabilityKind;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.runtime.RunRecorder;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import io.agentscope.harness.agent.IsolationScope;
import io.agentscope.harness.agent.filesystem.spec.SandboxFilesystemSpec;
import io.agentscope.harness.agent.sandbox.*;
import com.iceeboot.framework.service.agent.sandbox.storage.WorkspaceSync;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;

/** 预检和正式运行都按发布快照选择连接。SDK 配置仅存在于本次调用。 */
@Component
@RequiredArgsConstructor
public class AgentSandboxRegistry {
    private final SandboxConnections connections;
    private final SandboxEngines engines;
    private final AgentSecrets secrets;
    private final WorkspaceSync sync;

    /** 保留未使用 Spring 容器的嵌入式运行方式。 */
    public static AgentSandboxRegistry standalone(AgentProperties properties) {
        var secrets = new AgentSecrets(properties);
        return new AgentSandboxRegistry(new SandboxConnections(properties, null, secrets),
                new SandboxEngines(List.of(new E2bSandboxProvider(properties, null), new DockerSandboxProvider(properties))),
                secrets, new WorkspaceSync(properties, Optional.empty()));
    }

    public SandboxConnection validate(SandboxConfig template) {
        var connection = connections.resolve(template.provider());
        var engine = engines.require(connection.engine());
        if (!engine.reusable() && (template.idleSeconds() != 0 || template.maxLifetimeSeconds() != 0))
            throw new IceeBootException(ResponseMessage.Agent.SANDBOX_OPTIONS_INVALID);
        if (sync.enabled(connection.code()) && template.idleSeconds() > 0)
            throw new IceeBootException(ResponseMessage.Agent.SANDBOX_STORAGE_IDLE);
        engine.validate(connection, template);
        return connection;
    }

    public SandboxFilesystemSpec filesystem(PublishedAgent agent, String user, String session, RunRecorder recorder,
                                            List<AutoCloseable> resources) {
        var template = agent.capabilities().stream().filter(c -> c.kind() == CapabilityKind.SANDBOX
                        && Objects.equals(c.id(), agent.agent().sandboxTemplateId()) && c.enabled())
                .map(Capability::sandbox).findFirst()
                .orElseThrow(() -> new IceeBootException(ResponseMessage.Agent.SANDBOX_RELEASE_TEMPLATE_MISSING));
        var connection = validate(template);
        var workspace = new WorkspaceSpec();
        workspace.setRoot("/home/user/workspace");
        var env = new LinkedHashMap<String, String>();
        if (recorder != null && agent.agent().environment() != null)
            agent.agent().environment().forEach((key, value) -> env.put(key, secrets.decrypt(value)));
        workspace.setEnvironment(env);
        var scope = new WorkspaceSync.Scope(connection.code(), agent.agent().id(), agent.releaseId(), user, session);
        var request = new AgentSandboxProvider.Request(connection, template, workspace, user, session,
                agent.agent().id(), agent.releaseId(), agent.agent().environment(), recorder, resources,
                sandbox -> sync.restore(scope, recorder, sandbox));
        return engines.require(connection.engine()).filesystem(request).isolationScope(IsolationScope.SESSION);
    }

    public Sandbox probe(PublishedAgent agent) {
        var context = filesystem(agent, "", "", null, new ArrayList<>()).toSandboxContext();
        return create(context.getClient(), context);
    }

    @SuppressWarnings("unchecked")
    private static <T extends SandboxClientOptions> Sandbox create(SandboxClient<T> client, SandboxContext context) {
        return client.create(context.getWorkspaceSpec(), context.getSnapshotSpec(), (T) context.getClientOptions());
    }
}
