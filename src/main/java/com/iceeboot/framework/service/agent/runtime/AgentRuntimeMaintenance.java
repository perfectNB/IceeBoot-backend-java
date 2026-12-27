package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.framework.service.agent.impl.AgentJobStorage;
import com.iceeboot.framework.service.agent.impl.AgentJobWorker;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.service.agent.support.AgentDiagnostics;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** 独立维护共享沙箱池、连接和任务队列，清理回执不阻塞执行心跳。
 * @author CodeIcee
 */
@Component
@RequiredArgsConstructor
public class AgentRuntimeMaintenance {
    private final HarnessRuntimeFactory runtime;
    private final SandboxPoolDirectory sandboxes;
    private final AgentJobStorage jobs;
    private final AgentJobWorker worker;
    private final AgentRunControl control;
    private final AgentProperties properties;
    private final ScheduledExecutorService maintenance = Executors.newScheduledThreadPool(
            4, Thread.ofPlatform().daemon().name("agent-maintenance-", 0).factory());

    /** 等待表结构迁移完成，与支付补偿的调度开关隔离。 */
    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        maintenance.scheduleWithFixedDelay(() -> run("SANDBOX_REAP", sandboxes::reap), 5, 5, TimeUnit.SECONDS);
        maintenance.scheduleWithFixedDelay(() -> run("MCP_REAP", runtime::reapMcpClients), 5, 5, TimeUnit.SECONDS);
        maintenance.scheduleWithFixedDelay(() -> run("JOB_DISPATCH", worker::wake), 0, 1, TimeUnit.SECONDS);
        maintenance.scheduleWithFixedDelay(() -> run("JOB_RECOVERY", this::recover), 0, 1, TimeUnit.MINUTES);
    }

    /** 统一回收排队超时、失联回执和失联账本。 */
    private void recover() {
        jobs.expireQueue(properties.getQueueTimeoutSeconds());
        jobs.sweep();
        control.recoverStale();
    }

    /** 单次故障不能使后续清理永久停摆。 */
    private void run(String stage, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException error) {
            AgentDiagnostics.failure("", stage, "", error);
        }
    }

    /** 容器关闭时停止领取新任务。 */
    @PreDestroy
    public void close() {
        maintenance.shutdownNow();
    }
}
