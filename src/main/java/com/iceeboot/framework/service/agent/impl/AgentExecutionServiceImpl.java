package com.iceeboot.framework.service.agent.impl;

import com.iceeboot.framework.model.agent.memory.MemoryData.Turn;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.enums.ResultCodeEnum;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.enums.agent.*;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.*;
import com.iceeboot.framework.service.agent.IAgentPersistenceService;
import com.iceeboot.framework.service.agent.runtime.*;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.*;

import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class AgentExecutionServiceImpl implements IAgentExecutionService {
    private final IAgentPersistenceService store;
    private final RuntimeCache<String, PublishedAgent> releases = new RuntimeCache<>(64, Duration.ofSeconds(60));
    private final HarnessRuntimeFactory harness;
    private final AgentModelFactory models;
    private final AgentProperties properties;
    private final AgentRunControl control;
    private final IAgentQuotaService quota;
    private final Set<String> activeSessions = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final ObjectMapper json;
    private final IAgentConversationService conversations;
    private final IAgentFileService files;

    public AgentExecutionServiceImpl(
            IAgentPersistenceService store,
            HarnessRuntimeFactory harness,
            AgentModelFactory models,
            AgentProperties properties,
            ObjectMapper json,
            IAgentQuotaService quota,
            AgentRunControl control, IAgentConversationService conversations, IAgentFileService files) {
        this.store = store;
        this.harness = harness;
        this.models = models;
        this.properties = properties;
        this.quota = quota;
        this.control = control;
        this.json = json;
        this.conversations = conversations;
        this.files = files;
    }

    /** 同步调用沿用即时编号。 */
    @Override
    public InvokeResult invoke(String code, InvokeRequest request, Caller caller) {
        return invoke(code, request, caller, event -> {}, null, null);
    }

    /** 传统流式接口继续随连接关闭而取消。 */
    @Override
    public reactor.core.publisher.Flux<AgentProgress> stream(String code, InvokeRequest request, Caller caller) {
        return background(code, request, caller, null);
    }

    /** 统一实时调用和后台任务的事件生成，订阅生命周期由上层决定。 */
    @Override
    public reactor.core.publisher.Flux<AgentProgress> background(
            String code, InvokeRequest request, Caller caller, String runId) {
        return background(code, request, caller, runId, null);
    }

    /** 断点恢复沿用业务任务和事件游标，挂起信号在 SDK 完成会话落盘并释放资源后发出。 */
    @Override
    public reactor.core.publisher.Flux<AgentProgress> background(String code, InvokeRequest request,
            Caller caller, String runId, RunContinuation continuation) {
        return reactor.core.publisher.Flux.defer(() -> {
            var root = new java.util.concurrent.atomic.AtomicReference<String>(runId);
            var finished = new java.util.concurrent.atomic.AtomicBoolean();
            var sequence = new java.util.concurrent.atomic.AtomicLong();
            if (continuation != null) sequence.set(continuation.sequence);
            var cancellationSent = new java.util.concurrent.atomic.AtomicBoolean();
            Runnable disconnect = () -> {
                if (!finished.get() && root.get() != null && cancellationSent.compareAndSet(false,true)) {
                    try { control.cancel(root.get()); }
                    catch (IceeBootException race) {
                        if (!ResponseMessage.Agent.CANCEL_NOT_RUNNING.equals(race.getMessage()))
                            com.iceeboot.framework.service.agent.support.AgentDiagnostics.failure(root.get(),"CANCEL","",race);
                    }
                }
            };
            reactor.core.publisher.Flux<AgentProgress> work = reactor.core.publisher.Flux.<AgentProgress>create(sink -> {
                sink.onCancel(disconnect::run);
                try {
                    InvokeResult result = invoke(code, request, caller, event -> {
                        root.compareAndSet(null, event.rootRunId());
                        sequence.set(event.sequence());
                        sink.next(event);
                        if (sink.isCancelled()) disconnect.run();
                    }, runId, continuation);
                    finished.set(true);
                    if (continuation != null && !continuation.pending.isEmpty()) {
                        var item = continuation.pending.getFirst().item();
                        var waiting = new AgentProgress(sequence.incrementAndGet(), AgentProgressType.PHASE,
                                runId, runId, "", code, "等待用户答复", item.question(), item.id(), item.toolName(),
                                "WAITING_HUMAN", System.currentTimeMillis());
                        conversations.recordProgress(waiting);
                        sink.next(waiting);
                        sink.complete();
                        return;
                    }
                    AgentProgress done = new AgentProgress(sequence.incrementAndGet(), AgentProgressType.RUN_FINISHED,
                            result.runId(), result.runId(), "", code, "回答已完成", result.output(), "", "", "SUCCEEDED", System.currentTimeMillis());
                    conversations.recordProgress(done);
                    sink.next(done);
                    sink.complete();
                } catch (RuntimeException error) {
                    finished.set(true);
                    String message = error instanceof IceeBootException ? error.getMessage() : ResponseMessage.Agent.EXECUTION_FAILED;
                    String status = message.equals(ResponseMessage.Agent.EXECUTION_CANCELLED) ? "CANCELLED"
                            : message.equals(ResponseMessage.Agent.EXECUTION_TIMED_OUT) ? "TIMED_OUT" : "FAILED";
                    AgentProgress failure = new AgentProgress(sequence.incrementAndGet(), AgentProgressType.ERROR,
                            root.get(), root.get(), "", code, status.equals("CANCELLED") ? "执行已停止" : "本轮未完成", message, "", "", status, System.currentTimeMillis());
                    if (root.get() != null && failure.sequence() > 1
                            && !ResponseMessage.Agent.EXECUTION_CAPACITY_EXCEEDED.equals(message)) {
                        try { conversations.recordProgress(failure); }
                        catch (RuntimeException recordingFailure) {
                            com.iceeboot.framework.service.agent.support.AgentDiagnostics.failure(root.get(), "PROGRESS", "", recordingFailure);
                        }
                    }
                    sink.next(failure);
                    sink.complete();
                }
            }).subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic());
            return reactor.core.publisher.Flux.merge(work,
                    reactor.core.publisher.Flux.interval(Duration.ofSeconds(10)).map(tick ->
                            new AgentProgress(0, AgentProgressType.HEARTBEAT, root.get(), root.get(), "", code,
                                    "执行中", "", "", "", "RUNNING", System.currentTimeMillis())))
                    .takeUntil(event -> event.type() == AgentProgressType.RUN_FINISHED
                            || event.type() == AgentProgressType.ERROR || "WAITING_HUMAN".equals(event.status()));
        });
    }

    /** 每轮独立构造身份、工具权限和执行账本。 */
    private InvokeResult invoke(String code, InvokeRequest request, Caller caller, java.util.function.Consumer<AgentProgress> listener,
            String runId, RunContinuation continuation) {
        control.acquire(caller.userId(), code);
        List<AutoCloseable> resources = new CopyOnWriteArrayList<>();
        RunRecorder recorder = null;
        String sessionKey = null;
        boolean sessionAcquired = false;
        com.iceeboot.framework.entity.agent.AgentSessionDO conversation = null;
        String turnId = null;
        boolean turnStarted = false;
        AgentRunControl.Registration registration = null;
        try {
            AgentView view = store.getAgentByCode(code);
            String session = request.sessionId() == null || request.sessionId().isBlank()
                    ? UUID.randomUUID().toString() : request.sessionId();
            conversation = conversations.open(view.draft().id(),caller.userId(),session,
                    release(view.activeReleaseId()),request.input());
            PublishedAgent p = release(conversation.getReleaseId());
            if (!p.agent().enabled())
                throw new IceeBootException(ResponseMessage.Agent.AGENT_RELEASE_DISABLED);
            AtomicInteger budget = new AtomicInteger(properties.getMaxModelRequestsPerRun());
            recorder =
                    new RunRecorder(
                            runId,
                            "",
                            p,
                            caller,
                            store,
                            budget,
                            () -> quota.acquire(caller.userId()));

            boolean resuming = continuation != null && continuation.resuming();
            long executionMillis = properties.getExecutionTimeoutSeconds() * 1000L;
            if (continuation != null) {
                if (resuming) {
                    if (!p.releaseId().equals(continuation.releaseId)) throw new IceeBootException(ResponseMessage.Agent.RUN_INTERRUPTED);
                    executionMillis = Math.min(executionMillis, continuation.remainingMillis);
                }
                continuation.releaseId = p.releaseId();
                recorder.continueJob(continuation);
                recorder.enableInteractions(properties.getInteractionTimeoutSeconds() * 1000L);
            }
            recorder.limitModels(control);
            recorder.observeProgress(event -> {
                if (event.type() != AgentProgressType.TEXT_DELTA && event.type() != AgentProgressType.REASONING_DELTA) conversations.recordProgress(event);
                listener.accept(event);
            });
            sessionKey = p.agent().id() + ":" + caller.userId() + ":" + session;
            sessionAcquired = activeSessions.add(sessionKey);
            if (!sessionAcquired)
                throw new IceeBootException(
                        ResultCodeEnum.ERROR.getCode(),
                        ResponseMessage.Agent.EXECUTION_SESSION_BUSY);
            recorder.prepareTurn(request, conversations, session);
            turnId = recorder.id;
            List<Msg> input;
            if (resuming) {
                conversations.resume(conversation, turnId);
                input = List.of();
            } else {
                conversations.begin(conversation, turnId, request.input());
                input = List.of(new UserMessage(request.input()));
                if (continuation != null) continuation.questionId = input.getFirst().getId();
            }
            turnStarted = true;
            recorder.start(input);
            var heldSession = conversation;
            String owner = recorder.id;
            registration = control.register(owner, () -> conversations.renew(heldSession, owner));
            if (runId != null && store.cancellationRequested(owner)) control.cancel(owner);
            registration.check();
            var memory = Turn.EMPTY;
            if (caller.accessToken() != null && !request.input().startsWith(AgentRecoveryServiceImpl.RECOVERY_PREFIX)) {
                memory = conversations.prepareMemory(p, caller.userId());
            }
            if (continuation == null) recorder.useMemory(memory.context(), input.getFirst().getId());
            else recorder.useMemory(memory.context(), continuation.questionId);
            registration.check();
            recorder.beginStage("ENVIRONMENT", "首次模型调用前准备（含上下文恢复）");
            recorder.beginStage("ATTACHMENTS_LOAD", "读取本轮附件");
            // 按会话发布版区分直接模型输入与沙箱文件，禁止仅凭前端传入的附件编号访问其他会话。
            List<AgentFileContent> attached=files.bind(p.agent().id(),caller.userId(),session,turnId,recorder.turnAttachments());
            recorder.files(new RunFiles(files,p.agent().id(),caller.userId(),session,turnId,attached));
            recorder.endStage("ATTACHMENTS_LOAD", "SUCCEEDED");
            recorder.beginStage("ASSEMBLY", "装配技能与工具");
            var agent = harness.create(p, caller, recorder, budget, resources, session);
            recorder.endStage("ASSEMBLY", "SUCCEEDED");
            resources.add(agent);
            registration.check();
            RuntimeContext context =
                    RuntimeContext.builder()
                            .userId(caller.userId())
                            .sessionId(session)
                            .runId(recorder.executionId())
                            .build();
            AgentSessionLease lease = new AgentSessionLease(agent, context);
            recorder.trackSession(lease);
            resources.add(0, lease);
            io.agentscope.core.agent.AgentRun<Msg> prepared =
                    io.agentscope.core.agent.AgentRun.create(
                            p.agent().code(),
                            recorder.id,
                            () ->
                                    p.agent().outputFormat() == OutputFormat.JSON_SCHEMA
                                            ? agent.call(
                                                    input,
                                                    json.valueToTree(p.agent().outputSchema()),
                                                    context)
                                            : agent.call(input, context));
            registration.bind(prepared::interrupt);
            long started = System.nanoTime();
            Msg response = prepared.stream().last().block(Duration.ofMillis(executionMillis));
            registration.check();
            if (continuation != null && !continuation.pending.isEmpty()) {
                if (!recorder.suspended()) throw new IceeBootException(ResponseMessage.Agent.RUN_INTERRUPTED);
                continuation.budget = recorder.budgetState();
                continuation.remainingMillis = Math.max(1, executionMillis - (System.nanoTime() - started) / 1_000_000);
                return new InvokeResult(recorder.rootId, session, "", 0, 0, null, false);
            }
            RunDetail detail = store.runDetail(recorder.rootId);
            conversations.finishWithMemory(conversation, turnId, RunRecorder.text(response), memory);
            return new InvokeResult(
                    recorder.rootId, session,
                    RunRecorder.text(response),
                    detail.totalInputTokens(),
                    detail.totalOutputTokens(),
                    detail.totalCachedTokens(),
                    detail.usageKnown());
        } catch (RuntimeException e) {
            try {
                if (turnStarted) conversations.finish(conversation, turnId, recorder == null ? "" : recorder.partialOutput(),
                        isTimeout(e) ? "TIMED_OUT"
                                : registration != null && registration.cancelled() ? "CANCELLED" : "FAILED");
            } catch (RuntimeException recordingFailure) {
                if (recordingFailure != e) e.addSuppressed(recordingFailure);
            }
            recordTermination(recorder, registration, e);
            if (registration != null && registration.cancelled())
                throw new IceeBootException(409, ResponseMessage.Agent.EXECUTION_CANCELLED, e);
            if (isTimeout(e))
                throw new IceeBootException(504, ResponseMessage.Agent.EXECUTION_TIMED_OUT, e);
            if (e instanceof IceeBootException businessException) throw businessException;
            throw new IceeBootException(
                    ResultCodeEnum.ERROR.getCode(), ResponseMessage.Agent.EXECUTION_FAILED, e);
        } finally {
            if (registration != null) registration.close();
            List<AutoCloseable> closing = List.copyOf(resources);
            for (int i = closing.size() - 1; i >= 0; i--)
                try {
                    closing.get(i).close();
                } catch (Exception ignored) {
                    /* 终态清理继续释放其他资源，不输出凭据。 */
                }
            try {
                if (turnStarted) conversations.release(conversation,turnId);
            } catch (RuntimeException releaseFailure) {
                com.iceeboot.framework.service.agent.support.AgentDiagnostics.failure(
                        turnId, "SESSION_RELEASE", com.iceeboot.framework.service.agent.support.AgentDiagnostics.traceId(), releaseFailure);
            } finally {
                if (sessionAcquired) activeSessions.remove(sessionKey);
                control.release(caller.userId(), code);
            }
        }
    }

    /** 只缓存不可变发布快照，每次仍读取当前发布指针和会话绑定。 */
    private PublishedAgent release(String id) {
        if (id == null || id.isBlank()) return store.release(id);
        return releases.get(id, store::release);
    }

    /** 直接模型调用使用相同的额度和账本，不装配 Agent 工具。 */
    @Override
    public String invokeModel(ModelInvokeRequest request, Caller caller) {
        control.acquire(caller.userId(), "model:" + request.modelConfigId());
        RunRecorder recorder = null;
        AgentRunControl.Registration registration = null;
        try {
            ModelConfig model = store.model(request.modelConfigId());
            AgentSpec spec =
                    new AgentSpec(
                            0L,
                            "model_" + model.id(),
                            model.name(),
                            "",
                            "",
                            "",
                            model.id(),
                            null,
                            1,
                            true,
                            false,
                            null,
                            false,
                            OutputFormat.TEXT,
                            Map.of(),
                            model.generation(),
                            List.of(),
                            List.of(),
                            List.of(),
                            List.of(),
                            List.of(),
                            Map.of());
            PublishedAgent invocation =
                    new PublishedAgent("", 0, spec, model, List.of(), List.of());
            recorder =
                    new RunRecorder(
                            null,
                            "",
                            invocation,
                            caller,
                            store,
                            new AtomicInteger(1),
                            () -> quota.acquire(caller.userId()));
            List<Msg> messages = new ArrayList<>();
            if (request.systemPrompt() != null && !request.systemPrompt().isBlank())
                messages.add(
                        Msg.builder()
                                .role(MsgRole.SYSTEM)
                                .textContent(request.systemPrompt())
                                .build());
            messages.add(new UserMessage(request.input()));
            recorder.limitModels(control);
            recorder.start(messages);
            registration = control.register(recorder.id);
            registration.check();
            StringBuilder output = new StringBuilder();
            var task =
                    recorder.observe(models.create(model, null)).stream(
                                    messages, List.of(), models.options(model, null))
                            .doOnNext(
                                    response -> {
                                        if (response.getContent() != null)
                                            response.getContent().stream()
                                                    .filter(TextBlock.class::isInstance)
                                                    .map(TextBlock.class::cast)
                                                    .forEach(
                                                            block ->
                                                                    output.append(block.getText()));
                                    })
                            .then();
            registration
                    .apply(task)
                    .block(
                            Duration.ofSeconds(
                                    Math.min(120, properties.getExecutionTimeoutSeconds())));
            registration.check();
            recorder.succeed(output.toString());
            return output.toString();
        } catch (RuntimeException error) {
            recordTermination(recorder, registration, error);
            if (registration != null && registration.cancelled())
                throw new IceeBootException(409, ResponseMessage.Agent.EXECUTION_CANCELLED, error);
            if (isTimeout(error))
                throw new IceeBootException(504, ResponseMessage.Agent.EXECUTION_TIMED_OUT, error);
            if (error instanceof IceeBootException business) throw business;
            throw new IceeBootException(
                    ResultCodeEnum.ERROR.getCode(),
                    ResponseMessage.Agent.MODEL_INVOKE_FAILED,
                    error);
        } finally {
            if (registration != null) registration.close();
            control.release(caller.userId(), "model:" + request.modelConfigId());
        }
    }

    private void recordTermination(
            RunRecorder recorder,
            AgentRunControl.Registration registration,
            RuntimeException error) {
        if (recorder == null) return;
        try {
            if (registration != null && registration.cancelled()) {
                recorder.finish("CANCELLED", ResponseMessage.Agent.EXECUTION_CANCELLED);
                store.finishRun(
                        recorder.id, "CANCELLED", "", ResponseMessage.Agent.EXECUTION_CANCELLED);
            } else if (isTimeout(error)) {
                com.iceeboot.framework.service.agent.support.AgentDiagnostics.failure(
                        recorder.id, "TIMEOUT", recorder.traceId(), error);
                store.diagnose(recorder.id, "TIMEOUT", recorder.traceId());
                store.finishRun(
                        recorder.id, "TIMED_OUT", "", ResponseMessage.Agent.EXECUTION_TIMED_OUT);
            } else recorder.fail(error);
        } catch (RuntimeException recordingFailure) {
            if (recordingFailure != error) error.addSuppressed(recordingFailure);
        }
    }

    private static boolean isTimeout(Throwable error) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = error; cause != null && seen.add(cause); cause = cause.getCause())
            if (cause instanceof java.util.concurrent.TimeoutException) return true;
        return false;
    }

    @Override
    public void cancel(String id) {
        control.cancel(id);
    }
}
