package com.iceeboot.framework.service.agent;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.common.utils.TokenUtils;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.enums.agent.AgentProgressType;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.system.ISysUserService;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

/** 登录业务入口。身份只从当前请求提取，后台任务另用可信调度入口。
 * @author CodeIcee
 */
@Service
@RequiredArgsConstructor
public class AgentClient {
    private final IAgentExecutionService execution;
    private final AgentProperties properties;
    private final ISysUserService users;
    private final Validator validator;

    /** 单轮直接调用。 */
    public String chat(String code, String message) {
        return chat(code, message, null).output();
    }

    /** 多轮调用返回可继续使用的会话编号。 */
    public InvokeResult chat(String code, String message, String sessionId) {
        InvokeRequest request = validated(message, sessionId);
        return execution.invoke(code, request, authorize(code));
    }

    /** 只转发根智能体正文，避免把工具输入与推理过程暴露给业务用户。 */
    public Flux<String> stream(String code, String message) {
        return stream(code, message, null);
    }

    /** 流式调用在当前线程绑定身份，切换线程后不再读取登录上下文。 */
    public Flux<String> stream(String code, String message, String sessionId) {
        InvokeRequest request = validated(message, sessionId);
        Caller caller = authorize(code);
        return execution.stream(code, request, caller).handle((event, sink) -> {
            if (event.type() == AgentProgressType.ERROR) {
                sink.error(new IceeBootException(ResponseMessage.Agent.EXECUTION_FAILED));
            } else if (event.type() == AgentProgressType.TEXT_DELTA && event.rootRunId().equals(event.runId())) {
                sink.next(event.text());
            }
        });
    }

    /** 与控制台共用输入限制。 */
    private InvokeRequest validated(String message, String sessionId) {
        var request = new InvokeRequest(message, sessionId);
        if (!validator.validate(request).isEmpty()) throw new IceeBootException(ResponseMessage.Agent.INVALID_INVOCATION);
        return request;
    }

    /** 未配置业务权限的编码默认拒绝普通用户。 */
    private Caller authorize(String code) {
        Long id = TokenUtils.getCurrentUserId();
        String permission = properties.getInvocationPermissions().get(code);
        if (id == null || (!users.getUserRoles(id).contains("superAdmin")
                && (permission == null || permission.isBlank() || !users.getUserPermissions(id).contains(permission)))) {
            throw new IceeBootException(403, ResponseMessage.Agent.CALL_FORBIDDEN);
        }
        return new Caller(id.toString(), TokenUtils.getToken());
    }
}
