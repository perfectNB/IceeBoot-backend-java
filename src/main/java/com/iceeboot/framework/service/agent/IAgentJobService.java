package com.iceeboot.framework.service.agent;

import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.vo.agent.AgentJobVO;
import reactor.core.publisher.Flux;

/** 可续接的后台执行。
 * @author CodeIcee
 */
public interface IAgentJobService {
    /** 首次提交或读取已有回执。 */
    AgentJobVO submit(String code, String requestId, InvokeRequest request, Caller caller);

    /** 获取当前用户的任务状态。 */
    AgentJobVO status(String code, String id, Caller caller);

    /** 按事件序号续接。 */
    Flux<AgentProgress> events(String code, String id, long after, Caller caller);

    /** 显式取消是唯一由客户端发起的中断操作。 */
    AgentJobVO cancel(String code, String id, Caller caller);
}
