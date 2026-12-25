package com.iceeboot.framework.service.agent;

import com.iceeboot.framework.model.agent.*;

/** 智能体执行服务，调用方身份必须来自可信登录上下文。 */
public interface IAgentExecutionService {
    InvokeResult invoke(String code, InvokeRequest request, Caller caller);

    reactor.core.publisher.Flux<AgentProgress> stream(String code, InvokeRequest request, Caller caller);

    /** 使用服务端预分配的执行编号启动独立订阅。 */
    reactor.core.publisher.Flux<AgentProgress> background(String code, InvokeRequest request, Caller caller, String runId);

    /** 持久任务由执行节点传入当前检查点，禁止通过请求体创建检查点。 */
    reactor.core.publisher.Flux<AgentProgress> background(String code, InvokeRequest request, Caller caller,
            String runId, com.iceeboot.framework.service.agent.runtime.RunContinuation continuation);

    String invokeModel(ModelInvokeRequest request, Caller caller);

    void cancel(String id);
}
