package com.iceeboot.framework.service.agent.impl;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.enums.agent.AgentProgressType;
import com.iceeboot.framework.model.agent.AgentProgress;
import com.iceeboot.framework.service.agent.IAgentExecutionService;
import com.iceeboot.framework.service.agent.impl.AgentJobStorage.Claim;
import com.iceeboot.framework.service.agent.runtime.AgentEventNotifier;
import com.iceeboot.framework.service.agent.runtime.AgentRunControl;
import com.iceeboot.framework.service.agent.security.AgentJobAccess;
import com.iceeboot.framework.service.agent.support.AgentDiagnostics;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** 多节点通过数据库认领，进程内只执行已认领的任务。
 * @author CodeIcee
 */
@Component
@RequiredArgsConstructor
public class AgentJobWorker {
    private final AgentJobStorage jobs;
    private final IAgentExecutionService execution;
    private final AgentJobAccess access;
    private final AgentProperties properties;
    private final AgentRunControl control;
    private final AgentEventNotifier notifier;
    private final AtomicBoolean scanning = new AtomicBoolean();
    private final AtomicInteger inFlight = new AtomicInteger();

    /** 新任务提交后立即扫描，定时扫描负责进程重启和跨节点补偿。 */
    public void wake() {
        if (!scanning.compareAndSet(false, true)) return;
        Thread.startVirtualThread(() -> {
            try {
                dispatch();
            } catch (RuntimeException error) {
                AgentDiagnostics.failure("", "JOB_DISPATCH", "", error);
            } finally {
                scanning.set(false);
            }
        });
    }

    /** 并发饱和时保留排队状态，不将尚未执行的任务记为失败。 */
    private void dispatch() {
        if (inFlight.get() >= properties.getMaxConcurrentRuns()) return;
        for (Claim job : jobs.waiting(properties.getMaxQueuedJobs(), properties.getQueueTimeoutSeconds())) {
            if (inFlight.get() >= properties.getMaxConcurrentRuns()) break;
            if (!control.available(job.user(), job.code()) || !jobs.claim(job)) continue;
            inFlight.incrementAndGet();
            Thread.startVirtualThread(() -> execute(job));
        }
    }

    /** 认领后先恢复提交者身份，越过运行栅栏后不再自动重试外部调用。 */
    private void execute(Claim job) {
        boolean started = false;
        try {
            var pending = jobs.input(job);
            if (pending == null) return;
            var caller = access.restore(job.user(), job.code(), pending.loginFingerprint());
            started = jobs.start(job, properties.getQueueTimeoutSeconds());
            if (!started) return;
            notifier.publish(job.id(), List.of());
            Flux.defer(() -> execution.background(job.code(), pending.input(), caller, job.id(), pending.continuation()))
                    .bufferTimeout(64, Duration.ofMillis(120), true)
                    .publishOn(Schedulers.boundedElastic(), 8)
                    .doOnNext(batch -> persist(job, pending, batch))
                    .blockLast();
        } catch (RuntimeException error) {
            AgentDiagnostics.failure(job.id(), "JOB", "", error);
            if (started) jobs.fail(job.id());
            else {
                String message = ResponseMessage.Agent.EXECUTION_FAILED;
                if (error instanceof IceeBootException) message = ResponseMessage.Agent.JOB_SESSION_EXPIRED;
                jobs.reject(job, message);
            }
            notifier.publish(job.id(), List.of());
        } finally {
            inFlight.decrementAndGet();
        }
    }

    /** 回执与增量一起提交后发布通知，心跳不占游标。 */
    private void persist(Claim job, AgentJobStorage.Pending pending, List<AgentProgress> batch) {
        var events = batch.stream().filter(event -> event.type() != AgentProgressType.HEARTBEAT).toList();
        if (events.isEmpty()) {
            jobs.heartbeat(job.id());
            return;
        }
        AgentProgress last = events.getLast();
        if (last.sequence() == pending.continuation().sequence + 1 && last.type() == AgentProgressType.ERROR
                && ResponseMessage.Agent.EXECUTION_CAPACITY_EXCEEDED.equals(last.text()) && jobs.defer(job, pending)) return;
        String status = "RUNNING";
        if (last.type() == AgentProgressType.RUN_FINISHED || last.type() == AgentProgressType.ERROR) {
            status = last.status();
        }
        if ("WAITING_HUMAN".equals(last.status())) {
            jobs.pause(job, pending, events);
        } else {
            jobs.append(job.id(), events, status);
        }
        notifier.publish(job.id(), events);
    }
}
