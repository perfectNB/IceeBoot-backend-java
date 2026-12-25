package com.iceeboot.framework.service.agent.runtime;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.iceeboot.framework.vo.agent.AgentInteractionVO;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** 只随加密排队载荷落库。SDK 会话持有消息和未处理工具，业务侧保存授权关联及累计额度。
 * @author CodeIcee
 */
public final class RunContinuation {
    public ConcurrentMap<String, RunPlan> plans = new ConcurrentHashMap<>();
    public String questionId;
    public String releaseId;
    public String traceId;
    public long sequence;
    public long remainingMillis;
    public RunBudget.State budget;
    public ConcurrentMap<String, String> children = new ConcurrentHashMap<>();
    public ConcurrentMap<String, Integer> rounds = new ConcurrentHashMap<>();
    public ConcurrentMap<String, String> tickets = new ConcurrentHashMap<>();
    @JsonIgnore public final List<Wait> pending = Collections.synchronizedList(new ArrayList<>());

    /** 一个调用只关联自己的待办，恢复时再次核对调用编号和参数。
     * @author CodeIcee
     */
    public record Wait(String actor, AgentInteractionVO item) {}

    /** 首次调度尚未有持久化的事件游标。 */
    public boolean resuming() {
        return sequence > 0;
    }
}
