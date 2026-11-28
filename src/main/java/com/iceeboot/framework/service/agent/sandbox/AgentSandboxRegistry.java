package com.iceeboot.framework.service.agent.sandbox;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.enums.agent.CapabilityKind;
import com.iceeboot.framework.model.agent.Capability;
import com.iceeboot.framework.model.agent.PublishedAgent;
import com.iceeboot.framework.model.agent.SandboxConfig;
import com.iceeboot.framework.service.agent.runtime.RunRecorder;
import io.agentscope.harness.agent.IsolationScope;
import io.agentscope.harness.agent.filesystem.spec.SandboxFilesystemSpec;
import io.agentscope.harness.agent.sandbox.WorkspaceSpec;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class AgentSandboxRegistry {
    private final Map<String, AgentSandboxProvider> providers;

    public AgentSandboxProvider require(String code) {
        var provider = providers.get(code == null ? SandboxConfig.DEFAULT_PROVIDER : code);
        if (provider == null) throw new IceeBootException(ResponseMessage.Agent.SANDBOX_PROVIDER_UNKNOWN);
        return provider;
    }

    public SandboxFilesystemSpec filesystem(PublishedAgent agent, Map<String, String> environment,
            RunRecorder recorder) {
        SandboxConfig template = agent.capabilities().stream()
                .filter(c -> c.kind() == CapabilityKind.SANDBOX && Objects.equals(c.id(), agent.agent().sandboxTemplateId()))
                .map(Capability::sandbox)
                .findFirst()
                .orElseThrow(() -> new IceeBootException(ResponseMessage.Agent.SANDBOX_RELEASE_TEMPLATE_MISSING));
        WorkspaceSpec workspace = new WorkspaceSpec();
        workspace.setRoot("/home/user/workspace");
        workspace.setEnvironment(environment);
        int timeout = recorder == null ? 120 : Objects.requireNonNullElse(template.timeoutSeconds(), 600);
        return require(template.provider()).filesystem(template.templateId(), timeout, workspace, recorder)
                .isolationScope(IsolationScope.SESSION);
    }
}
