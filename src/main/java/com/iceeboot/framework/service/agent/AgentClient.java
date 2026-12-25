package com.iceeboot.framework.service.agent;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.common.utils.TokenUtils;
import com.iceeboot.framework.enums.agent.AgentProgressType;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.impl.AgentJobStorage;
import com.iceeboot.framework.service.agent.security.AgentJobAccess;
import com.iceeboot.framework.vo.agent.AgentJobVO;
import com.iceeboot.framework.vo.agent.AgentInteractionVO;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import java.util.UUID;

/** 业务端统一入口，全程使用登录请求身份和按编码配置的权限。
 * @author CodeIcee
 */
@Service
@RequiredArgsConstructor
public class AgentClient {
    private final IAgentExecutionService execution;
    private final IAgentJobService jobs;
    private final AgentJobStorage storage;
    private final AgentJobAccess access;
    private final ObjectMapper json;
    private final Validator validator;
    private final IAgentInteractionService interactions;

    /** 单轮直接调用。 */
    public String chat(String code, String message) {
        return chat(code, message, (String) null).output();
    }

    /** 多轮调用返回可继续使用的会话编号。 */
    public InvokeResult chat(String code, String message, String sessionId) {
        return execution.invoke(code, validated(message, sessionId), access.current(code));
    }

    /** 按目标类型解析已发布智能体的 JSON 输出，拒绝尾随文本和校验不通过的结果。 */
    public <T> T chat(String code, String message, Class<T> type) {
        String output = chat(code, message);
        try {
            T result = json.readerFor(type).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readValue(output);
            if (result == null || !validator.validate(result).isEmpty()) {
                throw new IceeBootException(ResponseMessage.Agent.JOB_OUTPUT_INVALID);
            }
            return result;
        } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
            throw new IceeBootException(ResponseMessage.Agent.JOB_OUTPUT_INVALID);
        }
    }

    /** 单轮后台任务自动生成唯一请求标识。 */
    public AgentJobVO submit(String code, String message) {
        return submit(code, message, null, UUID.randomUUID().toString());
    }

    /** 业务重试时传入同一请求号。 */
    public AgentJobVO submit(String code, String message, String sessionId, String requestId) {
        if (requestId == null || !requestId.matches("[a-zA-Z0-9_-]{1,64}")) {
            throw new IceeBootException(ResponseMessage.Agent.INVALID_INVOCATION);
        }
        return jobs.submit(code, requestId, validated(message, sessionId), access.current(code));
    }

    /** 返回排队进度、执行状态和终态结果。 */
    public AgentJobVO result(String runId) {
        String code = ownedCode(runId);
        return jobs.status(code, runId, access.current(code));
    }

    /** 仅查看当前用户拥有且仍有调用权限的任务的交互记录。 */
    public java.util.List<AgentInteractionVO> interactions(String runId) {
        String code = ownedCode(runId);
        return interactions.list(code, runId, access.current(code));
    }

    /** 补充模型所需的信息，不授予工具执行权。 */
    public void answer(String runId, String interactionId, String answer) {
        String code = ownedCode(runId);
        interactions.reply(code, runId, interactionId, access.current(code), answer, null);
    }

    /** 授权或拒绝指定的一次工具调用。 */
    public void confirm(String runId, String interactionId, boolean approved) {
        String code = ownedCode(runId);
        interactions.reply(code, runId, interactionId, access.current(code), null, approved);
    }

    /** 业务用户只能取消自己有权调用的任务。 */
    public AgentJobVO cancel(String runId) {
        String code = ownedCode(runId);
        return jobs.cancel(code, runId, access.current(code));
    }

    /** 仅转发正文、终态和待办通知，业务端按任务号获取自己可答复的内容。 */
    public Flux<AgentProgress> events(String runId, long after) {
        String code = ownedCode(runId);
        return jobs.events(code, runId, after, access.current(code)).handle((event, sink) -> {
            if ("WAITING_HUMAN".equals(event.status())) {
                sink.next(new AgentProgress(event.sequence(), AgentProgressType.PHASE, runId, runId, "", code,
                        "等待用户答复", "", event.callId(), "", event.status(), event.timestamp()));
            } else if (visible(event)) sink.next(event);
        });
    }

    /** 按登录用户反查真实编码，禁止根据前端提供的编码判断归属。 */
    private String ownedCode(String runId) {
        Long userId = TokenUtils.getCurrentUserId();
        if (userId == null) throw new IceeBootException(403, ResponseMessage.Agent.CALL_FORBIDDEN);
        return storage.ownedCode(userId.toString(), runId);
    }

    /** 一次订阅对应一次业务请求。 */
    public Flux<String> stream(String code, String message) {
        return stream(code, message, null);
    }

    /** 先绑定请求身份，重复订阅仍使用同一请求号，断开连接只释放读者。 */
    public Flux<String> stream(String code, String message, String sessionId) {
        InvokeRequest request = validated(message, sessionId);
        Caller caller = access.current(code);
        String requestId = UUID.randomUUID().toString();
        return Flux.defer(() -> {
            var job = jobs.submit(code, requestId, request, caller);
            // 纯文本流无法携带待办编号，提示业务改用 submit 和 events。
            return jobs.events(code, job.runId(), 0, caller).doOnNext(event -> {
                if ("WAITING_HUMAN".equals(event.status())) {
                    jobs.cancel(code, job.runId(), caller);
                    throw new IceeBootException(409, ResponseMessage.Agent.HUMAN_REQUIRED);
                }
            });
        }).subscribeOn(Schedulers.boundedElastic()).filter(this::visible).handle((event, sink) -> {
            if (event.type() == AgentProgressType.ERROR) {
                sink.error(new IceeBootException(ResponseMessage.Agent.EXECUTION_FAILED));
            } else if (event.type() == AgentProgressType.TEXT_DELTA) {
                sink.next(event.text());
            }
        });
    }

    /** 根任务正文之外只提供完成或失败事件。 */
    private boolean visible(AgentProgress event) {
        if (!event.rootRunId().equals(event.runId())) return false;
        return event.type() == AgentProgressType.TEXT_DELTA || event.type() == AgentProgressType.RUN_FINISHED
                || event.type() == AgentProgressType.ERROR;
    }

    /** 与控制台共用输入限制。 */
    private InvokeRequest validated(String message, String sessionId) {
        var request = new InvokeRequest(message, sessionId);
        if (!validator.validate(request).isEmpty()) throw new IceeBootException(ResponseMessage.Agent.INVALID_INVOCATION);
        return request;
    }
}
