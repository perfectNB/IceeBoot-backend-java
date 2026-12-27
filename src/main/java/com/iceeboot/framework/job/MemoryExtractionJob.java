package com.iceeboot.framework.job;

import com.iceeboot.framework.service.agent.memory.MemoryExtractionWorker;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.quartz.*;

@DisallowConcurrentExecution
public class MemoryExtractionJob implements Job {
    private final MemoryExtractionWorker worker;
    private final ThreadPoolTaskExecutor executor;

    public MemoryExtractionJob(MemoryExtractionWorker worker,
            @Qualifier("memoryExtractionExecutor") ThreadPoolTaskExecutor executor) {
        this.worker = worker;
        this.executor = executor;
    }

    @Override
    public void execute(JobExecutionContext context) {
        int available = executor.getMaxPoolSize() - executor.getActiveCount();
        if (available <= 0) return;
        for (long id : worker.pending(available)) {
            try {
                // 在线程内抢占租约。多节点重复投递或线程池拒绝不会消耗重试次数。
                executor.execute(() -> worker.process(id));
            } catch (TaskRejectedException full) {
                break;
            }
        }
    }
}
