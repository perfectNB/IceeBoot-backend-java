package com.iceeboot.framework.service.agent.sandbox;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.model.agent.SandboxConfig;
import io.agentscope.harness.agent.filesystem.spec.SandboxFilesystemSpec;
import org.springframework.stereotype.Component;

@Component
final class OpenSandboxProvider extends ImageSandboxProvider {
    OpenSandboxProvider(AgentProperties properties) { super(properties); }

    @Override public String engine() { return "OPENSANDBOX"; }

    @Override
    public void validate(SandboxConnection connection, SandboxConfig template) {
        if (connection.apiKey() == null || connection.apiKey().isBlank() || !connection.domain().isEmpty())
            throw new IceeBootException(ResponseMessage.Agent.SANDBOX_TARGET_INVALID);
        super.validate(connection, template);
    }

    @Override
    public void test(SandboxConnection connection) throws Exception {
        SandboxHttp.test(connection.endpoint() + "/v1/sandboxes", OpenSandboxApi.AUTH, connection.apiKey());
    }

    @Override
    public SandboxFilesystemSpec filesystem(Request request) {
        return new IsolatedFilesystemSpec(request, workspace -> new OpenSandboxWorkspace(workspace, request));
    }
}
