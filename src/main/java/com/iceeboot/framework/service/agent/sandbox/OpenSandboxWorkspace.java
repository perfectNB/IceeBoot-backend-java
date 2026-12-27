package com.iceeboot.framework.service.agent.sandbox;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.service.agent.runtime.ConfiguredTool;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.harness.agent.sandbox.*;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.UUID;

/** SDK 负责工作区投影，服务端负责实例寿命。归档只在沙箱中解包。 */
final class OpenSandboxWorkspace extends AbstractBaseSandbox implements SandboxFileTransfer {
    private final OpenSandboxApi api;
    private final AgentSandboxProvider.Request request;

    OpenSandboxWorkspace(WorkspaceSpec workspace, AgentSandboxProvider.Request request) {
        super(state(workspace));
        this.request = request;
        api = new OpenSandboxApi(request.connection());
    }

    private static SandboxState state(WorkspaceSpec workspace) {
        var state = new SandboxState() {};
        state.setWorkspaceSpec(workspace);
        state.setSessionId(UUID.randomUUID().toString());
        return state;
    }

    @Override protected String getWorkspaceRoot() { return getState().getWorkspaceSpec().getRoot(); }
    @Override public boolean supportsFileTransfer(String path) { return true; }
    @Override public void shutdown() throws Exception { api.destroy(); }
    @Override protected void doDestroyWorkspace() throws Exception { api.destroy(); }

    @Override
    protected void doSetupWorkspace() throws Exception {
        api.create(request.template().templateId(), request.timeout(), request.workspace().getEnvironment());
        mkdir(getWorkspaceRoot());
    }

    private void mkdir(String path) throws Exception {
        check(api.execute("/", "mkdir -p -- " + ConfiguredTool.shellQuote(path), 15));
    }

    private static void check(ExecResult result) {
        if (!result.ok()) throw new IceeBootException(ResponseMessage.Agent.SANDBOX_WORKSPACE_UPLOAD_FAILED);
    }

    @Override
    protected ExecResult doExec(RuntimeContext context, String command, int seconds) throws Exception {
        return api.execute(getWorkspaceRoot(), command, seconds);
    }

    @Override
    public void uploadFile(String path, byte[] bytes) throws Exception {
        mkdir(Path.of(path).getParent().toString());
        api.upload(path, bytes);
    }

    @Override public byte[] downloadFile(String path) throws Exception { return api.download(path); }

    @Override
    protected void doHydrateWorkspace(InputStream stream) throws Exception {
        String temp = "/tmp/" + UUID.randomUUID() + ".tar";
        api.upload(temp, stream.readAllBytes());
        try {
            check(api.execute(getWorkspaceRoot(), "tar -xf " + temp, 30));
        } finally {
            api.execute("/", "rm -f " + temp, 10);
        }
    }

    @Override
    protected InputStream doPersistWorkspace() throws Exception {
        String temp = "/tmp/" + UUID.randomUUID() + ".tar";
        try {
            check(api.execute(getWorkspaceRoot(), "tar -cf " + temp + " .", 30));
            return new ByteArrayInputStream(api.download(temp));
        } finally {
            api.execute("/", "rm -f " + temp, 10);
        }
    }
}
