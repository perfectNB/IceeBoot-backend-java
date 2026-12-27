package com.iceeboot.framework.service.agent.sandbox;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.service.agent.IAgentFileService;
import com.iceeboot.framework.service.agent.support.AgentDiagnostics;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.harness.agent.sandbox.*;
import lombok.RequiredArgsConstructor;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/** 统一按需启动、首次附件同步、超时与幂等释放。 */
@RequiredArgsConstructor
final class IsolatedSandbox implements Sandbox, SandboxFileTransfer {
    private final AgentSandboxProvider.Request request;
    private final Sandbox delegate;
    private boolean started;
    private boolean closed;
    private Thread timer;

    @Override
    public void start() throws Exception {
        if (request.recorder() == null || !request.template().lazyStart() || !request.recorder().canDeferSandbox())
            ensureStarted();
    }

    private synchronized void ensureStarted() throws Exception {
        if (closed) throw new IceeBootException(ResponseMessage.Agent.SANDBOX_CONNECTION_FAILED);
        if (started) return;
        var recorder = request.recorder();
        if (recorder != null) recorder.beginStage("SANDBOX_START", "启动沙箱与准备工作区");
        try {
            started = true;
            delegate.start();
            timer = Thread.startVirtualThread(this::expire);
            request.stage(delegate);
            if (recorder != null) recorder.endStage("SANDBOX_START", "SUCCEEDED");
        } catch (Exception failure) {
            try { shutdown(); } catch (Exception cleanup) { failure.addSuppressed(cleanup); }
            if (recorder != null) recorder.endStage("SANDBOX_START", "FAILED");
            throw failure;
        }
    }

    private void expire() {
        try {
            TimeUnit.SECONDS.sleep(request.timeout());
            shutdown();
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
        } catch (Exception failure) {
            AgentDiagnostics.failure(request.connection().code(), "SANDBOX_RELEASE", "", failure);
        }
    }

    @Override public void stop() throws Exception { shutdown(); }
    @Override public void close() throws Exception { shutdown(); }

    @Override
    public synchronized void shutdown() throws Exception {
        if (closed) return;
        if (timer != null && timer != Thread.currentThread()) timer.interrupt();
        if (started) delegate.shutdown();
        closed = true;
    }

    @Override public synchronized boolean isRunning() { return !closed && started && delegate.isRunning(); }
    @Override public SandboxState getState() { return delegate.getState(); }

    @Override
    public ExecResult exec(RuntimeContext context, String command, Integer timeout) throws Exception {
        ensureStarted();
        return delegate.exec(context, command, timeout);
    }

    @Override public InputStream persistWorkspace() throws Exception { ensureStarted(); return delegate.persistWorkspace(); }
    @Override public void hydrateWorkspace(InputStream stream) throws Exception { ensureStarted(); delegate.hydrateWorkspace(stream); }
    @Override public boolean supportsFileTransfer(String path) { return delegate instanceof SandboxFileTransfer; }

    private String target(String path) {
        if (path == null || path.isBlank() || path.indexOf(0) >= 0)
            throw new IceeBootException(ResponseMessage.Agent.FILE_INVALID);
        var root = Path.of(request.workspace().getRoot());
        var resolved = root.resolve(path).normalize();
        if (!resolved.startsWith(root) || resolved.equals(root)) throw new IceeBootException(ResponseMessage.Agent.FILE_INVALID);
        return resolved.toString();
    }

    @Override
    public void uploadFile(String path, byte[] data) throws Exception {
        String file = target(path);
        if (data == null || data.length > IAgentFileService.MAX_BYTES)
            throw new IceeBootException(ResponseMessage.Agent.FILE_INVALID);
        ensureStarted();
        ((SandboxFileTransfer) delegate).uploadFile(file, data);
    }

    @Override
    public byte[] downloadFile(String path) throws Exception {
        String file = target(path);
        ensureStarted();
        return ((SandboxFileTransfer) delegate).downloadFile(file);
    }
}
