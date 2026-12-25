package com.iceeboot.framework.service.agent;

import com.iceeboot.framework.model.agent.Caller;
import com.iceeboot.framework.vo.agent.AgentInteractionVO;

import java.util.List;

/** 人工提问与工具授权共用任务归属和单次消费规则。
 * @author CodeIcee
 */
public interface IAgentInteractionService {
    /** 查询自己的任务及其子智能体提出的待办。 */
    List<AgentInteractionVO> list(String code, String runId, Caller caller);

    /** 对指定任务下的待办答复，不能替其他用户决定。 */
    void reply(String code, String runId, String id, Caller caller, String answer, Boolean approved);

    /** 由执行节点登记模型提问或需要确认的原始调用摘要。 */
    void open(AgentInteractionVO item, String actorRunId, Caller caller);

    /** 执行节点领取一次答复，尚在等待时返回空值。 */
    String consume(String id, String actorRunId, Caller caller);

    /** 取消订阅或运行结束时清除未消费的回答。 */
    void close(String id);
}
