package com.iceeboot.framework.service.agent.sandbox;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.model.agent.SandboxConfig;
import io.agentscope.harness.agent.filesystem.spec.SandboxFilesystemSpec;
import io.agentscope.harness.agent.sandbox.impl.docker.*;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Component
final class DockerSandboxProvider extends ImageSandboxProvider {
    DockerSandboxProvider(AgentProperties properties) { super(properties); }

    @Override public boolean supportsRegistration() { return false; }
    @Override public String engine() { return "DOCKER"; }

    @Override
    public void validate(SandboxConnection connection, SandboxConfig template) {
        if (!properties.isDockerSandboxEnabled() || !"docker".equals(connection.code()))
            throw new IceeBootException(ResponseMessage.Agent.SANDBOX_CONNECTION_NOT_CONFIGURED);
        super.validate(connection, template);
    }

    @Override
    public void test(SandboxConnection connection) throws Exception {
        var process = new ProcessBuilder("docker", "version", "--format", "{{.Server.Version}}")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            if (!process.waitFor(5, TimeUnit.SECONDS) || process.exitValue() != 0)
                throw new IceeBootException(ResponseMessage.Agent.SANDBOX_CONNECTION_FAILED);
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    @Override
    public SandboxFilesystemSpec filesystem(Request request) {
        return new IsolatedFilesystemSpec(request, workspace -> {
            var context = new DockerFilesystemSpec().image(request.template().templateId())
                    .workspaceRoot(workspace.getRoot()).environment(workspace.getEnvironment())
                    .network("none").memorySizeBytes(512L * 1024 * 1024).cpuCount(1L)
                    .additionalRunArgs("--pull=never", "--cap-drop=ALL", "--security-opt=no-new-privileges",
                            "--pids-limit=128", "--log-driver=none")
                    .toSandboxContext();
            return new DockerSandboxClient().create(workspace, context.getSnapshotSpec(),
                    (DockerSandboxClientOptions) context.getClientOptions());
        });
    }
}
