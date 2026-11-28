package com.iceeboot.framework.service.agent.sandbox;

import com.iceeboot.framework.service.agent.runtime.RunRecorder;
import io.agentscope.harness.agent.filesystem.spec.SandboxFilesystemSpec;
import io.agentscope.harness.agent.sandbox.WorkspaceSpec;

/**
 * Spring Bean 名即模板保存的供应商编码。每次调用创建独立的工作区配置，预检时 recorder 为空。
 * 实现应在工作区就绪后通过 recorder.files().stage 同步本轮附件，并在 SDK 关闭沙箱时释放资源。
 */
public interface AgentSandboxProvider {
    SandboxFilesystemSpec filesystem(String templateId, int timeoutSeconds, WorkspaceSpec workspace,
            RunRecorder recorder);
}
