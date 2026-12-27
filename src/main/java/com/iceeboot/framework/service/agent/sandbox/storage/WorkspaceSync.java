package com.iceeboot.framework.service.agent.sandbox.storage;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.service.agent.runtime.RunRecorder;
import io.agentscope.harness.agent.sandbox.Sandbox;
import io.agentscope.harness.agent.sandbox.SandboxFileTransfer;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 只在实际启动时恢复，在根任务通过输出校验后保存。工作区与对话附件分开管理。 */
@Component
public final class WorkspaceSync {
    private final AgentProperties properties;
    private final Optional<WorkspaceStore> store;

    public WorkspaceSync(AgentProperties properties, Optional<WorkspaceStore> store) {
        this.properties = properties;
        this.store = store;
    }

    public boolean enabled(String code) {
        if (!properties.getSandboxStorage().getConnections().contains(code)) return false;
        if (store.isEmpty()) throw failed();
        return true;
    }

    public record Scope(String connection, long agent, String release, String user, String session) {}

    static String key(Scope request) {
        var scope = List.of(request.connection(), String.valueOf(request.agent()), request.release(),
                request.user(), request.session());
        var path = scope.stream().map(DigestUtils::sha256Hex).toList();
        return "iceeboot/workspaces/v1/" + String.join("/", path) + ".tar";
    }

    public void restore(Scope request, RunRecorder recorder, Sandbox sandbox) {
        if (recorder == null || !java.util.Objects.equals(recorder.rootId, recorder.id) || !enabled(request.connection())) return;
        var storage = store.orElseThrow(WorkspaceSync::failed);
        String key = key(request);
        recorder.beginStage("WORKSPACE_RESTORE", "恢复持久目录");
        try {
            byte[] data = storage.read(key);
            if (data != null) sandbox.hydrateWorkspace(new ByteArrayInputStream(WorkspaceArchive.sanitize(data)));
            else if (!sandbox.exec(null, "mkdir -p -- persistent", 10).ok()) throw failed();
            recorder.onWorkspaceSave(() -> save(storage, sandbox, key));
            recorder.endStage("WORKSPACE_RESTORE", "SUCCEEDED");
        } catch (Exception failure) {
            recorder.endStage("WORKSPACE_RESTORE", "FAILED");
            throw failed();
        }
    }

    static void save(WorkspaceStore storage, Sandbox sandbox, String key) {
        String temp = ".iceeboot-" + UUID.randomUUID() + ".tar";
        try {
            String command = "ulimit -f 16384 && mkdir -p -- persistent && tar -cf " + temp + " persistent";
            if (!sandbox.exec(null, command, 20).ok()) throw failed();
            byte[] bytes = ((SandboxFileTransfer) sandbox).downloadFile(sandbox.getState().getWorkspaceSpec().getRoot() + "/" + temp);
            storage.write(key, WorkspaceArchive.sanitize(bytes));
        } catch (Exception failure) {
            throw failed();
        } finally {
            try { sandbox.exec(null, "rm -f -- " + temp, 5); }
            catch (Exception ignored) { /* 专用目录使用独立实例，实例销毁时一并清理。 */ }
        }
    }

    private static IceeBootException failed() {
        return new IceeBootException(ResponseMessage.Agent.SANDBOX_STORAGE_FAILED);
    }
}
