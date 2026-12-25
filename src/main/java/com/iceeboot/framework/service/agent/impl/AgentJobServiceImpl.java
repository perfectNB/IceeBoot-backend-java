package com.iceeboot.framework.service.agent.impl;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.enums.agent.AgentProgressType;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.*;
import com.iceeboot.framework.service.agent.support.AgentDiagnostics;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import com.iceeboot.framework.vo.agent.AgentJobVO;
import lombok.RequiredArgsConstructor;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/** 任务生产者独立订阅，SSE 只读持久化事件，不持有执行生命周期。
 * @author CodeIcee
 */
@Service
@RequiredArgsConstructor
public class AgentJobServiceImpl implements IAgentJobService {
    private final AgentJobStorage jobs;
    private final AgentJsonCodec codec;
    private final IAgentExecutionService execution;

    /** 先获得唯一请求号，再启动一次执行。 */
    @Override
    public AgentJobVO submit(String code, String requestId, InvokeRequest request, Caller caller) {
        String fingerprint = DigestUtils.sha256Hex(codec.json(List.of(code, request)));
        String id = UUID.randomUUID().toString();
        String session = request.sessionId();
        if (session == null || session.isBlank()) session = UUID.randomUUID().toString();
        try {
            jobs.insert(id, caller.userId(), code, session, requestId, fingerprint);
        } catch (DuplicateKeyException duplicate) {
            return jobs.duplicate(caller.userId(), requestId, fingerprint);
        }
        var input = new InvokeRequest(request.input(), session, request.attachmentIds());
        Flux.defer(() -> execution.background(code, input, caller, id))
                .bufferTimeout(64, Duration.ofMillis(120), true)
                .publishOn(Schedulers.boundedElastic(), 8)
                .doOnNext(batch -> persist(id, batch))
                .subscribe(ignored -> {}, error -> {
                    AgentDiagnostics.failure(id, "JOB", "", error);
                    jobs.fail(id);
                });
        return new AgentJobVO(id, session, "RUNNING", 0);
    }

    /** 心跳不占游标，终态随最后一批事件原子写入。 */
    private void persist(String id, List<AgentProgress> batch) {
        var events = batch.stream().filter(event -> event.type() != AgentProgressType.HEARTBEAT).toList();
        if (events.isEmpty()) {
            jobs.heartbeat(id);
        } else {
            AgentProgress last = events.getLast();
            String status = "RUNNING";
            if (last.type() == AgentProgressType.RUN_FINISHED || last.type() == AgentProgressType.ERROR) {
                status = last.status();
            }
            jobs.append(id, events, status);
        }
    }

    /** 执行登记前或刚完成时允许重复取消。 */
    private void interrupt(String id) {
        try {
            execution.cancel(id);
        } catch (IceeBootException error) {
            if (!ResponseMessage.Agent.CANCEL_NOT_RUNNING.equals(error.getMessage())) throw error;
        }
    }

    /** 隔离不同调用者的执行记录。 */
    @Override
    public AgentJobVO status(String code, String id, Caller caller) {
        return jobs.require(caller.userId(), code, id);
    }

    /** 每个订阅独立维护游标，慢读者按块追赶。 */
    @Override
    public Flux<AgentProgress> events(String code, String id, long after, Caller caller) {
        var initial = status(code, id, caller);
        if (after < 0 || after > initial.lastSequence()) {
            throw new IceeBootException(400, ResponseMessage.Agent.INVALID_INVOCATION);
        }
        return Flux.create(sink -> Thread.startVirtualThread(() -> {
            long cursor = after;
            long heartbeat = System.currentTimeMillis();
            try {
                while (!sink.isCancelled()) {
                    var job = status(code, id, caller);
                    if (cursor < job.lastSequence()) {
                        var block = jobs.read(id, cursor);
                        if (block.isEmpty()) throw new IceeBootException(410, ResponseMessage.Agent.RUN_NOT_FOUND);
                        for (var event : block) {
                            if (sink.isCancelled()) return;
                            sink.next(event);
                            cursor = event.sequence();
                        }
                        continue;
                    }
                    if (!"RUNNING".equals(job.status())) {
                        sink.complete();
                        return;
                    }
                    long now = System.currentTimeMillis();
                    if (now - heartbeat >= 10000) {
                        sink.next(new AgentProgress(0, AgentProgressType.HEARTBEAT, id, id, "", code,
                                "执行中", "", "", "", "RUNNING", now));
                        heartbeat = now;
                    }
                    Thread.sleep(250);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                sink.complete();
            } catch (RuntimeException error) {
                sink.error(error);
            }
        }));
    }

    /** 持久化取消请求，随后通知本机或远端的执行控制器。 */
    @Override
    public AgentJobVO cancel(String code, String id, Caller caller) {
        var job = status(code, id, caller);
        if ("RUNNING".equals(job.status())) {
            jobs.cancel(id);
            interrupt(id);
        }
        return status(code, id, caller);
    }
}
