package com.iceeboot.framework.job;

import com.iceeboot.framework.service.agent.runtime.AgentRunControl;
import lombok.RequiredArgsConstructor;
import org.quartz.*;

/** 定期结束已失去心跳的执行，覆盖服务快速重启后的超时窗口。 */
@DisallowConcurrentExecution
@RequiredArgsConstructor
public class AgentRunRecoveryJob implements Job {
    private final AgentRunControl control;

    @Override
    public void execute(JobExecutionContext context) {
        control.recoverStale();
    }
}
