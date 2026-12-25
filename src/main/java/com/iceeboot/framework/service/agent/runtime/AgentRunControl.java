package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.service.agent.IAgentPersistenceService;
import com.iceeboot.framework.service.agent.support.AgentDiagnostics;

import jakarta.annotation.PreDestroy;

import org.springframework.stereotype.Component;

import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** 本节点执行控制；取消标志持久化，其他节点通过心跳轮询接收。 */
@Component
public class AgentRunControl implements AutoCloseable {
    private static final long RENEW_INTERVAL = TimeUnit.SECONDS.toNanos(10);
    private static final long RENEW_DEADLINE = TimeUnit.SECONDS.toNanos(50);
    private final IAgentPersistenceService store;
    private final AgentProperties properties;
    private final Semaphore capacity;
    private final Map<String, Integer> users = new HashMap<>();
    private final Map<String, Integer> agents = new HashMap<>();
    private final Map<Long, Integer> models = new HashMap<>();

    /** 供队列跳过繁忙用户或智能体，真正进入运行时仍需原子获取许可。 */
    public synchronized boolean available(String user, String agent) {
        return capacity.availablePermits() > 0
                && users.getOrDefault(user, 0) < properties.getMaxConcurrentRunsPerUser()
                && agents.getOrDefault(agent, 0) < properties.getMaxConcurrentRunsPerAgent();
    }

    /** 直接调用与排队任务使用同一组限制。 */
    public synchronized void acquire(String user, String agent) {
        if (!available(user, agent)) throw new IceeBootException(429, ResponseMessage.Agent.EXECUTION_CAPACITY_EXCEEDED);
        acquire();
        users.merge(user, 1, Integer::sum);
        agents.merge(agent, 1, Integer::sum);
    }

    /** 在执行结束后清除空闲键。 */
    public synchronized void release(String user, String agent) {
        decrement(users, user);
        decrement(agents, agent);
        release();
    }

    /** 主模型、备用模型、摘要模型和子智能体共用实际连接的并发额度。 */
    synchronized void enterModel(Long model) {
        if (models.getOrDefault(model, 0) >= properties.getMaxConcurrentRequestsPerModel()) {
            throw new IceeBootException(429, ResponseMessage.Agent.EXECUTION_CAPACITY_EXCEEDED);
        }
        models.merge(model, 1, Integer::sum);
    }

    /** 取消、异常和完成时均归还模型额度。 */
    synchronized void leaveModel(Long model) {
        decrement(models, model);
    }

    /** 无剩余占用时删除计数。 */
    private <K> void decrement(Map<K, Integer> counts, K key) {
        int remaining = counts.getOrDefault(key, 0) - 1;
        if (remaining > 0) counts.put(key, remaining);
        else counts.remove(key);
    }
    private final Map<String, Registration> running = new ConcurrentHashMap<>();
    private final ScheduledExecutorService monitor =
            Executors.newSingleThreadScheduledExecutor(
                    task -> {
                        Thread thread = new Thread(task, "agent-run-control");
                        thread.setDaemon(true);
                        return thread;
                    });

    public AgentRunControl(IAgentPersistenceService store, AgentProperties properties) {
        this.store = store;
        this.properties = properties;
        capacity = new Semaphore(properties.getMaxConcurrentRuns());
    }

    public void acquire() {
        if (!capacity.tryAcquire())
            throw new IceeBootException(429, ResponseMessage.Agent.EXECUTION_CAPACITY_EXCEEDED);
    }

    public void release() {
        capacity.release();
    }

    /** 无会话的模型调用只检查取消状态。 */
    public Registration register(String id) {
        return register(id, () -> true);
    }

    /** 每十秒按持有人续租，持续无法确认租约时主动停止。 */
    public Registration register(String id, java.util.function.BooleanSupplier renew) {
        var renewedAt = new java.util.concurrent.atomic.AtomicLong(System.nanoTime());
        Registration entry = new Registration(id);
        running.put(id, entry);
        entry.poll =
                monitor.scheduleWithFixedDelay(
                        () -> {
                            try {
                                long elapsed = System.nanoTime() - renewedAt.get();
                                if (elapsed >= RENEW_DEADLINE) entry.cancel();
                                else if (elapsed >= RENEW_INTERVAL) {
                                    if (!renew.getAsBoolean()) entry.cancel();
                                    else renewedAt.set(System.nanoTime());
                                }
                                if (store.cancellationRequested(id)) entry.cancel();
                                else store.heartbeat(id);
                            } catch (RuntimeException error) {
                                AgentDiagnostics.failure(
                                        id, "CONTROL", AgentDiagnostics.traceId(), error);
                            }
                        },
                        0,
                        1,
                        TimeUnit.SECONDS);
        return entry;
    }

    public void cancel(String id) {
        if (!store.requestCancellation(id))
            throw new IceeBootException(409, ResponseMessage.Agent.CANCEL_NOT_RUNNING);
        Registration entry = running.get(id);
        if (entry != null) entry.cancel();
    }

    public int recoverStale() {
        return store.interruptStale(Math.max(30, properties.getExecutionTimeoutSeconds() + 30L));
    }

    @Override
    @PreDestroy
    public void close() {
        running.values().forEach(Registration::cancel);
        monitor.shutdownNow();
    }

    public final class Registration implements AutoCloseable {
        private final String id;
        private final Sinks.Empty<Void> cancellation = Sinks.empty();
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private ScheduledFuture<?> poll;
        private final java.util.concurrent.atomic.AtomicReference<Runnable> stop =
                new java.util.concurrent.atomic.AtomicReference<>();

        private Registration(String id) {
            this.id = id;
        }

        private void cancel() {
            if (cancelled.compareAndSet(false, true)) {
                Runnable action = stop.get();
                try {
                    if (action != null) action.run();
                } finally {
                    cancellation.tryEmitEmpty();
                }
            }
        }

        public void bind(Runnable action) {
            stop.set(action);
            if (cancelled.get()) action.run();
        }

        public boolean cancelled() {
            return cancelled.get();
        }

        public void check() {
            if (cancelled())
                throw new IceeBootException(409, ResponseMessage.Agent.EXECUTION_CANCELLED);
        }

        public <T> Mono<T> apply(Mono<T> task) {
            return task.takeUntilOther(cancellation.asMono());
        }

        @Override
        public void close() {
            if (poll != null) poll.cancel(false);
            running.remove(id, this);
        }
    }
}
