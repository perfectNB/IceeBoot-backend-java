package com.iceeboot.framework.service.agent.event;

import com.iceeboot.framework.model.agent.AgentBusinessEvent;
import com.iceeboot.framework.service.agent.IAgentBusinessEventService;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import com.iceeboot.framework.service.agent.support.AgentDiagnostics;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.*;

/** 本地业务事件同步验证登录身份，出站通知使用独立工作线程，避免拖慢智能体执行和会话心跳。
 * @author CodeIcee
 */
@Component
@RequiredArgsConstructor
public class AgentEventDispatcher {
    private final IAgentBusinessEventService eventService;
    private final AgentEventOutbox outbox;
    private final ApplicationEventPublisher publisher;
    private final AgentSecrets secrets;
    private final AgentWebhook webhook;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("agent-events").factory());
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore slots = new Semaphore(4);

    /** 在原登录线程及业务事务内同步入队。 */
    @EventListener
    public void receive(AgentBusinessEvent event) {
        eventService.trigger(event);
    }

    /** 表迁移完成后再开始消费。 */
    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        timer.scheduleWithFixedDelay(this::dispatch, 2, 2, TimeUnit.SECONDS);
    }

    /** 跨节点竞争由持久化租约仲裁，限制在途数量。 */
    private void dispatch() {
        try {
            outbox.collect();
            for (long id : outbox.pending(System.currentTimeMillis())) {
                if (!slots.tryAcquire()) break;
                workers.submit(() -> {
                    try {
                        deliver(id);
                    } catch (RuntimeException failure) {
                        AgentDiagnostics.failure("", "EVENT_DELIVERY", "", failure);
                    } finally {
                        slots.release();
                    }
                });
            }
        } catch (RuntimeException failure) {
            AgentDiagnostics.failure("", "EVENT_COLLECT", "", failure);
        }
    }

    /** 网络或订阅方异常时仅写固定诊断，避免记录第三方响应、凭据及回调路径。 */
    void deliver(long id) {
        var task = outbox.claim(id, System.currentTimeMillis());
        if (task == null) return;
        boolean accepted = false;
        String detail;
        try {
            if (!task.active()) {
                detail = "绑定已停用或配置已变更";
            } else if ("SPRING".equals(task.channel())) {
                publisher.publishEvent(task.notice());
                accepted = true;
                detail = "已发布本地事件";
            } else {
                int code = webhook.send(task.url(), secrets.decrypt(task.secretCipher()), task.notice());
                accepted = code >= 200 && code < 300;
                detail = "HTTP " + code;
            }
        } catch (Exception failure) {
            detail = "通知发送失败";
        }
        outbox.finish(task, accepted, detail, System.currentTimeMillis());
    }

    /** 停止领取，未完成通知可由其他节点恢复。 */
    @PreDestroy
    public void close() {
        timer.shutdownNow();
        workers.shutdownNow();
    }
}
