package com.iceeboot.framework.service.agent.sandbox;

import com.iceeboot.framework.model.agent.SandboxConfig;
import com.iceeboot.framework.service.agent.runtime.RunRecorder;
import io.agentscope.harness.agent.filesystem.spec.SandboxFilesystemSpec;
import io.agentscope.harness.agent.sandbox.WorkspaceSpec;
import java.util.function.Consumer;
import io.agentscope.harness.agent.sandbox.Sandbox;
import java.util.List;
import java.util.Map;

/** 引擎的无状态入口。每次运行获得独立文件系统，预检不复用会话或传递用户变量。 */
public interface AgentSandboxProvider {
    String engine();
    default boolean supportsRegistration() { return true; }
    default boolean reusable() { return false; }
    void validate(SandboxConnection connection, SandboxConfig template);
    void test(SandboxConnection connection) throws Exception;
    SandboxFilesystemSpec filesystem(Request request);

    record Request(SandboxConnection connection, SandboxConfig template, WorkspaceSpec workspace,
                   String user, String session, long agent, String release, Map<String, String> encryptedEnvironment,
                   RunRecorder recorder,
                   List<AutoCloseable> resources, Consumer<Sandbox> prepareWorkspace) {
        public int timeout() {
            if (recorder == null) return 120;
            return template.timeoutSeconds() == null ? 600 : template.timeoutSeconds();
        }

        public void stage(Sandbox sandbox) {
            prepareWorkspace.accept(sandbox);
            if (recorder != null && recorder.files() != null) recorder.files().stage(sandbox, recorder);
        }

        @Override public String toString() { return "SandboxRequest[" + connection.code() + "]"; }
    }
}
