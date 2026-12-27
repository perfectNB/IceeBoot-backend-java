package com.iceeboot.framework.service.agent.sandbox;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import io.agentscope.harness.agent.filesystem.spec.SandboxFilesystemSpec;
import io.agentscope.harness.agent.sandbox.*;
import io.agentscope.harness.agent.sandbox.snapshot.SandboxSnapshotSpec;
import lombok.RequiredArgsConstructor;

import java.util.function.Function;

/** 一轮一个实例。恢复会话只恢复工作区定义，绝不从会话中读取实例地址或凭据。 */
@RequiredArgsConstructor
final class IsolatedFilesystemSpec extends SandboxFilesystemSpec {
    private final AgentSandboxProvider.Request request;
    private final Function<WorkspaceSpec, Sandbox> factory;

    @Override protected WorkspaceSpec workspaceSpec() { return request.workspace(); }
    @Override protected SandboxSnapshotSpec snapshotSpec() { return null; }
    @Override protected SandboxClient<?> createClient() { return new Client(); }

    @Override
    protected SandboxClientOptions clientOptions() {
        return new SandboxClientOptions() {
            @Override public String getType() { return request.connection().engine(); }
            @Override public SandboxClient<?> createClient() { return new Client(); }
            @Override public String getWorkspaceRoot() { return workspaceSpec().getRoot(); }
        };
    }

    private final class Client implements SandboxClient<SandboxClientOptions> {
        @Override
        public Sandbox create(WorkspaceSpec workspace, SandboxSnapshotSpec snapshot, SandboxClientOptions options) {
            var sandbox = new IsolatedSandbox(request, factory.apply(workspace));
            request.resources().add(sandbox);
            return sandbox;
        }

        @Override public Sandbox resume(SandboxState state) { return create(state.getWorkspaceSpec(), null, null); }
        @Override public String serializeState(SandboxState state) { return "{}"; }

        @Override
        public SandboxState deserializeState(String ignored) {
            var state = new SandboxState() {};
            state.setSessionId(java.util.UUID.randomUUID().toString());
            state.setWorkspaceSpec(workspaceSpec());
            return state;
        }

        @Override
        public void delete(Sandbox sandbox) {
            try {
                sandbox.shutdown();
            } catch (Exception failure) {
                throw new IceeBootException(ResponseMessage.Agent.SANDBOX_RELEASE_FAILED);
            }
        }
    }
}
