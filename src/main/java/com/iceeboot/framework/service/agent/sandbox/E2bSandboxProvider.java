package com.iceeboot.framework.service.agent.sandbox;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.service.agent.runtime.ReleasedE2bFilesystemSpec;
import com.iceeboot.framework.service.agent.runtime.RunRecorder;
import io.agentscope.extensions.sandbox.e2b.E2bCodec;
import io.agentscope.harness.agent.filesystem.spec.SandboxFilesystemSpec;
import io.agentscope.harness.agent.sandbox.WorkspaceSpec;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;

@RequiredArgsConstructor
public class E2bSandboxProvider implements AgentSandboxProvider {
    private final AgentProperties.E2b connection;

    @Override
    public SandboxFilesystemSpec filesystem(String templateId, int timeoutSeconds,
            WorkspaceSpec workspace, RunRecorder recorder) {
        if (!StringUtils.hasText(connection.getApiKey()) || !StringUtils.hasText(connection.getApiBaseUrl())
                || !StringUtils.hasText(connection.getDomain())) {
            throw new IceeBootException(ResponseMessage.Agent.SANDBOX_CONNECTION_NOT_CONFIGURED);
        }
        var spec = new ReleasedE2bFilesystemSpec();
        if (recorder != null) {
            spec.observe(recorder, sandbox -> {
                if (recorder.files() != null) recorder.files().stage(sandbox, recorder);
            });
        }
        return spec.apiKey(connection.getApiKey())
                .apiBaseUrl(connection.getApiBaseUrl())
                .domain(connection.getDomain())
                .templateId(templateId)
                .workspaceRoot(workspace.getRoot())
                .workspaceSpec(workspace)
                .codec(E2bCodec.JSON)
                .sandboxTimeoutSeconds(timeoutSeconds);
    }
}
