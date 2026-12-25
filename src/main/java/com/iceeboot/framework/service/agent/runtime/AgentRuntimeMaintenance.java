package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.framework.service.agent.impl.AgentJobStorage;
import com.iceeboot.framework.service.agent.support.AgentDiagnostics;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** 各节点独立回收本机沙箱，清理数据库回执不阻塞执行心跳。
 * @author CodeIcee
 */
@Component
@RequiredArgsConstructor
public class AgentRuntimeMaintenance {
    private final HarnessRuntimeFactory runtime;
    private final AgentJobStorage jobs;
    private final ScheduledExecutorService maintenance = Executors.newScheduledThreadPool(
            2, Thread.ofPlatform().daemon().name("agent-maintenance-", 0).factory());

    /** 等待表结构迁移完成，与支付补偿的调度开关隔离。 */
    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        maintenance.scheduleWithFixedDelay(() -> run("SANDBOX_REAP", runtime::reapSandboxes), 5, 5, TimeUnit.SECONDS);
        maintenance.scheduleWithFixedDelay(() -> run("JOB_RECOVERY", jobs::sweep), 0, 1, TimeUnit.MINUTES);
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
