package com.iceeboot.framework.service.agent.impl;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.enums.agent.AgentProgressType;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.*;
import com.iceeboot.framework.service.agent.runtime.AgentEventNotifier;
import com.iceeboot.framework.service.agent.security.AgentJobAccess;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import com.iceeboot.framework.vo.agent.AgentJobVO;
import lombok.RequiredArgsConstructor;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.FluxSink;

import java.util.List;
import java.util.UUID;

/** 提交只负责排队，SSE 读者离开时不影响后台任务。
 * @author CodeIcee
 */
@Service
@RequiredArgsConstructor
public class AgentJobServiceImpl implements IAgentJobService {
    private final AgentJobStorage jobs;
    private final AgentJsonCodec codec;
    private final IAgentExecutionService execution;
    private final AgentJobWorker worker;
    private final AgentEventNotifier notifier;
    private final AgentProperties properties;
    private final AgentJobAccess access;

    /** 幂等匹配原始输入，服务端生成的会话号不参与摘要。 */
    @Override
    public AgentJobVO submit(String code, String requestId, InvokeRequest request, Caller caller) {
        String fingerprint = DigestUtils.sha256Hex(codec.json(List.of(code, request)));
        String id = UUID.randomUUID().toString();
        String session = request.sessionId();
        if (session == null || session.isBlank()) session = UUID.randomUUID().toString();
        var input = new InvokeRequest(request.input(), session, request.attachmentIds(),
                request.skillCodes(), request.continuePlanRunId());
        var pending = new AgentJobStorage.Pending(input, access.fingerprint(caller));
        var receipt = jobs.enqueue(id, caller.userId(), code, requestId, fingerprint, pending, properties.getMaxQueuedJobs());
        worker.wake();
        return receipt;
    }

    /** 隔离不同调用者的执行记录。 */
    @Override
    public AgentJobVO status(String code, String id, Caller caller) {
        return jobs.require(caller.userId(), code, id);
    }

    /** 仅订阅任务，不重放提交请求。 */
    @Override
    public Flux<AgentProgress> events(String code, String id, long after, Caller caller) {
        var initial = status(code, id, caller);
        if (after < 0 || after > initial.lastSequence()) {
            throw new IceeBootException(400, ResponseMessage.Agent.INVALID_INVOCATION);
        }
        return Flux.create(sink -> Thread.startVirtualThread(() -> read(code, id, after, caller, sink)));
    }

    /** 通知连续时直接转发本地事件，跨节点和发生缺口时按已提交游标补读。 */
    private void read(String code, String id, long cursor, Caller caller, FluxSink<AgentProgress> sink) {
        try (var reader = notifier.subscribe(id)) {
            sink.onCancel(reader::close);
            long heartbeat = System.currentTimeMillis();
            List<AgentProgress> events = List.of();
            long committed = cursor;
            while (!sink.isCancelled()) {
                if (events.isEmpty() || events.getFirst().sequence() != cursor + 1) {
                    var job = status(code, id, caller);
                    committed = job.lastSequence();
                    events = List.of();
                    if (cursor < job.lastSequence()) events = jobs.read(id, cursor);
                    if (events.isEmpty()) {
                        if (!"RUNNING".equals(job.status()) && !"QUEUED".equals(job.status()) && !"WAITING_HUMAN".equals(job.status())) {
                            if (cursor == 0 || cursor < job.lastSequence()) sink.next(terminal(code, job));
                            sink.complete();
                            return;
                        }
                        long now = System.currentTimeMillis();
                        if (now - heartbeat >= 10000) {
                            String title = "执行中";
                            if ("QUEUED".equals(job.status())) title = "排队中";
                            if ("WAITING_HUMAN".equals(job.status())) title = "等待用户答复";
                            sink.next(new AgentProgress(0, AgentProgressType.HEARTBEAT, id, id, "", code,
                                    title, "", "", "", job.status(), now));
                            heartbeat = now;
                        }
                    }
                }
                for (var event : events) {
                    if (sink.isCancelled()) return;
                    sink.next(event);
                    cursor = event.sequence();
                    if (event.type() == AgentProgressType.RUN_FINISHED || event.type() == AgentProgressType.ERROR) {
                        sink.complete();
                        return;
                    }
                }
                if (cursor < committed && !events.isEmpty()) {
                    events = List.of();
                    continue;
                }
                events = reader.await();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            sink.complete();
        } catch (RuntimeException error) {
            sink.error(error);
        }
    }

    /** 事件过期、排队取消或节点丢失时，按回执返回最后结果。 */
    private AgentProgress terminal(String code, AgentJobVO job) {
        AgentProgressType type = AgentProgressType.ERROR;
        String text = job.error();
        if ("SUCCEEDED".equals(job.status())) {
            type = AgentProgressType.RUN_FINISHED;
            text = job.output();
        } else if ("CANCELLED".equals(job.status())) text = ResponseMessage.Agent.EXECUTION_CANCELLED;
        if (text == null) text = ResponseMessage.Agent.RUN_INTERRUPTED;
        return new AgentProgress(Math.max(1, job.lastSequence()), type, job.runId(), job.runId(), "", code,
                "任务已结束", text, "", "", job.status(), System.currentTimeMillis());
    }

    /** 停止排队或通知已启动的执行控制器。 */
    @Override
    public AgentJobVO cancel(String code, String id, Caller caller) {
        var job = status(code, id, caller);
        if ("QUEUED".equals(job.status()) || "RUNNING".equals(job.status()) || "WAITING_HUMAN".equals(job.status())) {
            jobs.cancel(id);
            notifier.publish(id, List.of());
            try {
                execution.cancel(id);
            } catch (IceeBootException error) {
                if (!ResponseMessage.Agent.CANCEL_NOT_RUNNING.equals(error.getMessage())) throw error;
            }
        }
        return status(code, id, caller);
    }
}
