package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.framework.service.agent.support.AgentDiagnostics;
import io.agentscope.extensions.sandbox.e2b.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** 一次只允许一个执行持有沙箱。只保留连接状态，不保留上轮身份或回调。
 * @author CodeIcee
 */
final class SessionSandboxPool {
    private final Map<Key, Idle> idle = new HashMap<>();
    private boolean closed;

    /** 发布快照冻结模板与环境变量。
     * @author CodeIcee
     */
    record Key(String user, String session, long agent, String release, String template) {}

    /** @author CodeIcee */
    record Idle(E2bSandboxState state, E2bSandboxClientOptions options, long expires, long idleUntil) {}

    /** 取出即移除，不让新任务借到即将到期的连接。 */
    Idle take(Key key, int reserveSeconds) {
        Idle entry;
        synchronized (idle) {
            entry = idle.remove(key);
        }
        if (entry == null) return null;
        long now = System.nanoTime();
        if (now < entry.idleUntil() && now + TimeUnit.SECONDS.toNanos(reserveSeconds) < entry.expires()) {
            return entry;
        }
        destroy(entry);
        return null;
    }

    /** 固定云端寿命，不因多次周转重新计时。 */
    void offer(Key key, Idle entry) {
        Idle discard = entry;
        synchronized (idle) {
            if (!closed && idle.size() < 32 && System.nanoTime() < entry.idleUntil()) {
                discard = idle.put(key, entry);
            }
        }
        if (discard != null) destroy(discard);
    }

    /** 在锁外调用云端释放接口。 */
    void reap(boolean shutdown) {
        List<Idle> removed = new ArrayList<>();
        synchronized (idle) {
            if (shutdown) closed = true;
            idle.values().removeIf(entry -> {
                if (!closed && System.nanoTime() < entry.idleUntil()) return false;
                removed.add(entry);
                return true;
            });
        }
        removed.forEach(this::destroy);
    }

    /** 清理失败仍由云端总寿命兜底。 */
    private void destroy(Idle entry) {
        try {
            new E2bSandbox(entry.state(), entry.options()).shutdown();
        } catch (Exception error) {
            AgentDiagnostics.failure("", "SANDBOX_RELEASE", "", error);
        }
    }
}
